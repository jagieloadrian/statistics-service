# Cutover: sign-in with Authentik

Backend and UI change together, there is no transition mode. People cannot use the dashboards for a few minutes. Device
and broker ingestion keeps working, because the old pod serves until the new one is ready.

Lost on purpose: accounts and passwords, saved preferences, dashboard shares with people, dashboard owners. Dashboards
from before stay without an owner: only admins edit them, and only admins see the private ones.

## 1. Authentik

1. Merge homelab-infra `feature-21/statistics-oidc-client` and wait for Flux.
2. In Authentik, Directory → Users → your account → Groups: add `statistics-admin` and, to test sharing,
   `statistics-team-family`.
3. A pod must reach the keys. Expected: JSON with one RSA key.

   ```bash
   kubectl -n apps run jwks --rm -it --restart=Never --image=curlimages/curl -- \
     -sS "https://auth.<domain>/application/o/statistics/jwks/"
   ```

   If it fails, stop here: every sign-in would end with 503.

## 2. Dump and trial on a copy

```bash
ssh storage 'sudo -u postgres pg_dump -Fc -n statistics <POSTGRES_DB>' > ~/statistics-before-v3.dump
ssh storage 'sudo -u postgres psql -Atc "show server_version"'
```

Restore it into a throwaway Postgres of the same major version and start the new service on it. Port 5432 must be free.

```bash
docker run -d --name stats-v3-trial -p 5432:5432 -e POSTGRES_USER=stats -e POSTGRES_PASSWORD=stats \
  -e POSTGRES_DB=stats postgres:<major>
docker exec -i stats-v3-trial pg_restore -U stats -d stats --no-owner --no-acl < ~/statistics-before-v3.dump
docker exec stats-v3-trial psql -U stats -d stats -c 'ALTER ROLE stats SET search_path = statistics'
./gradlew runLocal
```

Check, then stop the service and remove the container with `docker rm -fv stats-v3-trial`:

```bash
curl -s localhost:8080/health/ready
curl -s localhost:8080/api/v3/dashboards
docker exec stats-v3-trial psql -U stats -d stats -Atc 'SELECT version, success FROM flyway_schema_history ORDER BY 1'
```

Expected: ready, your dashboards listed, version 3 with `t`.

## 3. Release

Merging changes the settings at once and the image only after CI has built it. Pause Flux so both arrive together.

1. `flux suspend kustomization statistics-service statistics-ui`
2. Merge StatisticsService, then Statistics-UI. Wait until CI has committed the new image tag in both repos.
3. `flux resume kustomization statistics-service statistics-ui`, then for each of the two
   `flux reconcile kustomization <app> --with-source`, because Flux looks at the repos only once a day.
4. `kubectl -n apps rollout status deploy/statistics-service` and the same for `statistics-ui`.

## 4. Checks

| Check | Expected |
|-------|----------|
| `curl https://statistics.<domain>/api/v3/auth/config` | issuer `https://auth.<domain>/application/o/statistics/`, client `statistics` |
| `curl -o /dev/null -w '%{http_code}' https://statistics.<domain>/api/v3/me` | 401 |
| Web at `https://statistics.<domain>/` | Authentik, back to the app, Account shows name, e-mail, `admin`, `family` |
| Web at `http://statistics.home.arpa/` | sign-in refused, only the HTTPS address is registered |
| Desktop app | browser opens, app signs in by itself |
| New dashboard with visibility `groups`, team `family` | a second account in `statistics-viewer` and `statistics-team-family` opens it and has no Edit button |
| Account without a role group | Authentik refuses the login |
| Sign out on the web | back at the sign-in button, next sign-in asks Authentik |
| One device and one pub/sub collector | records keep arriving, `GET /sources/{id}/status` moves |
| 15 minutes later | next request leads to the sign-in screen, one click returns |

## Rollback

Revert both merges and let CI build, or for an immediate return also set the previous image tags in the two
`release.yaml` files. V3 only adds, so the previous image runs on the migrated schema with its old accounts. Dashboards
switched to `groups` are then visible to their owner and admins only; those created after the cutover have no owner.
Keep the old Vault keys until step 5.

## 5. One release later

Add `V<next>__drop_local_identity.sql`. From then on rollback needs the dump.

```sql
ALTER TABLE definitions DROP COLUMN owner_id;
DROP TABLE dashboard_shares, auth_tokens, users;
```

Then remove `ADMIN_PASSWORD` and `OIDC_CLIENT_SECRET` from Vault `secret/apps/statistics-service`.
