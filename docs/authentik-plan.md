# Plan: Authentik as the identity provider for StatisticsService

Status: built, not deployed. Spec: [006](../specs/006-authentik-identity/spec.md), cutover:
[quickstart.md](../specs/006-authentik-identity/quickstart.md). Standard: `general/04-backend` (Identity and roles). Related: Statistics-UI
`docs/authentik-plan.md`, homelab-infra `docs/authentik.md`.

## Where we are

- Homelab runs Authentik 2026.11 at `https://auth.<domain>` with Google sign-in. New accounts are inactive until an
  admin approves them. Authelia is gone. The client for statistics is on a branch (phase 0).
- Spec 005 built sign-in against Authelia: the backend redeems the code, keeps users, passwords, roles and sessions.
  The cluster runs with password sign-in only (`OIDC_ISSUER` is empty).

## Decisions

- **No user table.** Identity, name, e-mail, role and groups come from the access token on every request.
- **Records point at `sub`.** The app stores a `sub` only as the key of preferences and as the owner of a dashboard.
- **Sharing goes to Authentik groups, not to people.** Without a user table there is no list of people to pick from.
  Groups are managed in Authentik, travel in the token and need no Authentik API call.
- **No transition mode.** Accepting old sessions beside tokens would need both identity models at once. Backend and
  UI are released together, with a short outage for people. Device and broker ingestion keeps working.
- **OIDC is required.** Without an issuer the service does not start. Only the local profile (`runLocal`) runs without
  one: it signs in a fixed user with groups from the local config (`general/06-devops-homelab`). Tests sign their own
  tokens.

## Groups

| Group | Meaning |
|-------|---------|
| `statistics-admin`, `statistics-editor`, `statistics-viewer` | role; the highest one wins, none means 403 |
| `statistics-team-<name>`, for example `statistics-team-family` | audience for sharing, gives no role |

The app ignores every group outside the `statistics-` prefix, including `admins` and `family`.

## Data model

| Today | Target |
|-------|--------|
| `users`, `auth_tokens` | removed |
| `users.prefs` | `user_prefs (org_id, sub, prefs)`, key `(org_id, sub)` |
| `definitions.owner_id` | `definitions.owner_sub`, nullable; no owner means admin only, as now |
| `dashboard_shares.user_id` | `dashboard_group_shares (org_id, dashboard_id, group_name)` |
| dashboard visibility `users` | `groups` |

A dashboard is visible to admins, its owner, everyone when visibility is `all`, and members of a shared team when it
is `groups`.

## API

| Route | Change |
|-------|--------|
| `GET /auth/config` | issuer, client ID, scopes |
| `GET /me` | `{sub, email, name, role, teams, prefs}`, all but `prefs` from the token |
| `PUT /me/prefs` | keyed by `sub` |
| `GET`/`PUT /dashboards/{id}/shares` | `{"groups": ["statistics-team-family"]}`, only `statistics-team-*` accepted |
| `GET /dashboards/{id}` | adds `canEdit` for the caller, so the UI stops showing Edit on other people's dashboards |
| `/auth/login`, `/auth/logout`, `/auth/oidc*`, `/me/password`, `/users*` | removed |

These are breaking changes. Spec 006 decides the version (constitution II); `/api/v2/ingest` stays as it is.

## Phase 0: Authentik (homelab-infra, branch `feature-21/statistics-oidc-client`)

Written and tested in a throwaway Authentik 2026.11.0, not deployed yet. Client ID and `aud` are `statistics`, scopes
`openid email profile`, tokens RS256 for 15 minutes, no refresh token. The access token carries `sub`, `name`, `email`
and `groups`; `email_verified` is always false, so nothing may depend on it.

Left for the live cluster:

1. Merge, then add the owner to `statistics-admin`.
2. Check that a pod reaches the JWKS at `https://auth.<domain>`: DNS from the cluster and the certificate.
   Authentik admits only the ingress gateway, so the call goes through it.

## Phase 1: Backend (spec 006)

1. Constitution, major version: it now requires app-managed roles and a working app without an IdP. Both go.
2. Verify tokens with Ktor `bearer`, `java-jwt` and `jwks-rsa`: signature, `iss`, `aud`, `exp`, `nbf`. JWKS cached,
   refreshed on an unknown `kid`. Bad or missing token 401, no role 403, both with the shared error body.
3. One function maps groups to role and teams. The principal is `sub`, role, teams, name, e-mail.
4. Migration V3 only adds: `user_prefs`, `owner_sub`, `dashboard_group_shares`, visibility `users` to `groups`.
5. Remove the user, session, password and code-exchange code, `ADMIN_EMAIL`, `ADMIN_PASSWORD`, `AUTH_LOCAL` and
   `OIDC_CLIENT_SECRET`. `OIDC_ISSUER` is `https://auth.${DOMAIN}/application/o/statistics/`.
6. Tests: expired, wrong audience, wrong issuer, unknown `kid`, no role, two roles, role change on the next token,
   owner, team member and outsider on a shared dashboard, a group outside `statistics-team-*` rejected.

## Phase 2: Cutover

1. Take a database dump and try V3 on a copy.
2. Release backend and UI together, then check web and desktop sign-in and one shared dashboard.
3. One release later, a migration drops `users`, `auth_tokens`, `dashboard_shares` and `owner_id`.
4. Delete the Authelia compose, old env keys and Vault keys. Update README, `api-v2.md` and PROJECT-STATUS.

## What existing users lose

The `sub` of an Authentik account cannot be derived from the old table, so nothing is linked automatically:

- records, datasets, sources and dashboards stay;
- dashboards lose their owner and become admin-managed;
- shares with people are dropped, an admin shares again with a team;
- preferences start from defaults.

## Risks

- Authentik down means nobody can sign in. Tokens already issued work until they expire. Ingestion is not affected.
- An editor sees only the teams they belong to, because the list comes from their own token.
- Group changes take effect with the next token, up to 15 minutes.
