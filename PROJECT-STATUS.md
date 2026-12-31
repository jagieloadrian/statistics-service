# Project Status

Updated 2026-12-31. Features: [spec 004 universal stats platform](specs/004-universal-stats-platform/spec.md)
(tasks: [tasks.md](specs/004-universal-stats-platform/tasks.md)), [spec 005 OIDC sign-in](specs/005-oidc-login/spec.md)
(tasks: [tasks.md](specs/005-oidc-login/tasks.md)), [spec 006 identity from Authentik tokens](specs/006-authentik-identity/spec.md)
(tasks: [tasks.md](specs/006-authentik-identity/tasks.md)).

## Sign-in through Authentik (deployed 2026-12-30)

- No user table: identity, role and teams come from the access token on every request; `/api/v3` for people,
  `/api/v2/ingest` unchanged. Dashboards are shared with `statistics-team-*` groups.
- `bearer` instead of Ktor's `jwt` provider, which would turn 403 and 503 into 401.
- Access tokens last 15 minutes without a refresh token, so people click through sign-in again after that.
- Left: `feature-28/drop-account-tables` (V6) removes the old account tables. Merge it last and after a dump: there is no
  way back without one. Then remove `ADMIN_PASSWORD` and `OIDC_CLIENT_SECRET` from Vault.

## Completed

Backend (this repo, spec 004 built on branch `feature-2/update-ktor-plugin`):

| Slice | Commit | Content |
|-------|--------|---------|
| S0 | 9735ec1 | plugin modules, v1 API, Redis stack removed |
| Foundation | a603ad2 | Postgres schema, `Db`, definition store |
| US1 | e2abdb1 | push ingest, mapper, record store + query, source status, v2 API |
| US2 | 081b3d3 | calculated measures (`Expr`), `definitions/temperature.json` / `epidemic.json` |
| US3 | fbfb33a | export/import, dataset reference guard (409, `?force=true`) |
| US4 | 74bac67 | accounts, roles, bearer tokens, dashboard visibility + shares |
| US6 | a8c442b | `examples/collector.py`, `.docs/Collector_Apps.md` |
| Polish | c9fc443 | README, OpenAPI summary test, performance numbers |
| Deps | b0b3581 | version catalog `gradle/libs.versions.toml`, Kotlin 2.4.21, Ktor 3.6.0, Gradle 9.8.2 |
| Cleanup | f345b77 | specs 001-003, v1 contract archive and old notes removed |
| Refactor | c0fa477, 25fea6f, 450e935 | layered packages (controller/service/repository/model/db/di/exception), Flyway, Exposed |
| Tests | dabe96c | Kotest (FunSpec) |

`./gradlew build` green, 47 tests (Kotest, Testcontainers Postgres).

Frontend (`Statistics-UI`, branch `004-universal-stats-platform`): US1 b7d59d0, US2 ce0384f,
US3 156efe4, US4 0a3d3d2, README 9c7679b, deps f4dc599, layered packages + `model/` 79b81a0,
Kotest b8e061e, dead code removed + logic out of screens 7e55873. `jvmTest` (13) green;
js/wasm compile again.

OIDC sign-in (spec 005, branch `005-oidc-login` in both repos):

| Slice | Backend | Frontend | Content |
|-------|---------|----------|---------|
| Setup | 0039e89 | — | java-jwt + jwks-rsa, `AUTH_LOCAL` / `OIDC_*` keys, Authelia dev compose |
| Foundation | 1211cf9 | — | V2 migration (nullable password, oidc issuer/subject), `GET /auth/config`, fake provider for tests |
| US1 | 4db2aa7 | 031b6b2 | start + code exchange, ID-token check, viewer on first sign-in; web redirect flow |
| US2 | f025860 | — | link by verified email, admin via `ADMIN_EMAIL` without `ADMIN_PASSWORD` |
| US3 | f8fbaa9 | c7fd89b | `AUTH_LOCAL=false` → 403 on password routes; Account hides password change |
| US4 | — | bbe632b | desktop loopback sign-in (system browser, Cancel), `jdk.httpserver` module |
| Docs | 498aedd | 4277c10 | README sections, merged into 004 `api-v2.md` |

Backend `./gradlew build` green, 65 tests (18 new in `OidcAuthTest`, offline against an in-test
provider). Frontend `jvmTest` 20 green (callback parser, loopback receiver); js/wasm compile; `jvmJar` builds.

Cleanup (branch `feature-6/cleaning-and-refactoring`, 85f6fbe..a836372): unused Ktor modules and KHealth
dropped (plain `/health` and `/ready` routes, no jitpack repo), dead code removed; still 65 tests green.
Kubernetes + Istio (a3a212e..48489ec): `.devops/k8s` manifests (constitution 2.3.0), `TRUST_PROXY` for the
client IP behind the gateway; 66 tests green. Not tried on a live cluster yet.

Enterprise cleanup + homelab platform contract (same branch, 077f46d..HEAD, constitution 2.4.0): request
validation at the boundary (Ktor RequestValidation, 400 `ApiError`), no `!!`, no comments, kotlin.time;
`/health/live` + `/health/ready` (503 without DB), Prometheus `/metrics`, JSON logs with `traceId`
(`LOG_FORMAT=plain`), SIGTERM drain + exit 0, OIDC timeouts + `traceparent`, fail-fast config; ktlint +
warnings-as-errors gate, Java 21; Jib multi-arch image, contract CI tags, Renovate; manifests per contract
(HTTPRoute `/api/`, AuthorizationPolicy, ConfigMap, Flux ImagePolicy), in-repo Postgres/Istio Gateway
removed. 74 tests green; image, probes, drain and manifests verified locally (README "Definition of Ready").

UI refactor along the "Czytelny Interfejs" guide (M3, Laws of UX, Baymard), frontend branch
`feature-6/cleaning-and-refactoring`, 984a4db..HEAD: one tonal palette, labelled controls, window size classes
(navigation bar under 840dp, admin list *or* detail under 600dp), validation when a field is left, Undo snackbar
for deleting users and sources, list editors that wrap on narrow windows, 18 accent colours. Backend: `accent`
in prefs (validated against the 18 ids). Frontend `jvmTest` green (incl. contrast check of every accent), js/wasm
compile; checked in headless Chrome against a mock backend at 390 and 1280 px, light and dark.

Pub/sub ingestion (branch `feature-7/pubsub-ingestion` in both repos, constitution 2.5.0): `BROKER=none|kafka|jetstream`
picks one broker; sources opt in with channel `pubsub` (HTTP push to them → 409). One consumer thread per app
(`BrokerConsumer`) shares token check, mapping (`IngestService`), rejection recording, metrics and back-off;
`KafkaBroker` / `JetStreamBroker` only poll and commit/ack. Kafka: topic + key = source id; JetStream: subject
`<prefix>.<sourceId>`, stream created/updated by the app, durable pull consumer. `/auth/config` gains `pubsub`
for the source editor's address hint. Local `.devops/kafka-compose`, `.devops/nats-compose`. Verified by hand with
both composes (late broker start, DB outage, NATS restart). Rebased on feature-6 (jacoco 88% gate). Follow-ups:
SIGTERM budget 8 s drain + 2 s Netty + 3 s consumer (DI closes the consumer before the pool; measured 12.1 s with a
blocked query and a blocked broker message), pgjdbc connect 2 s / socket 60 s, pubsub sources need `identity` in
every rule (backend + UI). Then a DRY/conventions pass in both repos (errors, users, definitions, mapping, config,
broker, OIDC, test setup; UI roles/kinds, PlatformApi, no comments, visibility). 151 tests green, coverage
instruction 95.5 %, line 97.2 %, branch 92.9 %; UI jvmTest 45 green.

Helm (2026-11-02, constitution 2.6.0): `.devops/k8s` replaced by `.devops/helm/` — Flux HelmRelease of the
platform's shared chart `charts/app`, config inline in `values.env`, secrets in Vault
`secret/apps/statistics-service` (ExternalSecret, `secrets: true`); CI bumps the tag in `release.yaml`, `devops.yml`
validates with `helm template` + kubeconform.

Cleanup (2026-11-03, branch `feature-9/broker-coroutines`): the broker consumer runs as a coroutine on
`Dispatchers.IO` instead of a raw thread, with no `runBlocking`. `module()` and `configureDI()` are suspend, so the
admin bootstrap no longer uses `runBlocking`. Config classes and loaders are one file per section (db, oidc, kafka,
jetstream). `Secrets.kt` is split into `Passwords.kt` and `Tokens.kt`. 152 tests green.

CI (2026-11-13, branch `feature-15/devops-own-manifests`): `devops.yml` no longer checks out the chart's private
repository (it failed with `Not Found`); it validates `values.env` and `.devops/helm` with kubeconform only.

## Decisions

- UI languages: Polish and English as two Kotlin files behind one interface instead of XML resources. A missing text does
  not compile, the switch is instant and the web build loads nothing extra. Details of server errors stay in English.
- Old v1 API dropped entirely; RPi devices get the new URL + source token (`.docs/Device_Ingest.md`).
- One organisation (`org_id = 1`), built for multi-org. Redis compose removed; the old Redis data
  stays on disk only (`.devops/redis-compose/redis-data`, git-ignored, root-owned).
- No in-process plugins: custom logic lives in collector apps over the ingest API.
- Contract additions during US4: editors read datasets and `/users` (widget builder, share picker);
  `GET /dashboards/{id}/shares`; viewers query only datasets of dashboards they can see.
- Ingest rate limit is a fixed 50 requests/s per source; batches give more records/s.
- Raw queries are capped at 10 000 rows per query, not per series.
- Schema via Flyway (`db/migration/V1__init.sql`, `baselineOnMigrate`: databases from the old
  startup schema are marked V1). SQL through Exposed DSL; analytic measures stay checked SQL text.
- Services own transactions (`db.tx`), repositories run inside them; models only in `model/`.
- Health probes are plain routes per the homelab contract (`/health/live`, `/health/ready` with a DB
  check), no KHealth; its `hide()` wrap hid the whole routing root from OpenAPI in Ktor 3.6.
- No comments in code; deliberate simplifications go into commit messages and this file.
- detekt skipped: 1.23.x is built against Kotlin 2.0, 2.x is still alpha; ktlint is the style gate.
- Import (`Bundle`) and mapping tests keep collecting errors in their result instead of RequestValidation:
  import reports per-item errors by contract, mapping needs the stored dataset.
- OIDC: the backend redeems the code and answers the existing opaque session token, so every route,
  expiry and logout stay as they were; IdP tokens are discarded, no refresh tokens, no RP logout.
  PKCE verifier + state are made by the backend and kept by the client (no crypto in KMP).
  ID token: RS256 via JWKS (ES256 when needed), issuer/audience/expiry checked, no nonce.
  Email from userinfo when the token lacks it. Email/name are not synced after creation.
- `GET /auth/config` omits `oidc` when no provider is set (API-wide `explicitNulls = false`).
- Accent colours are Material 2 "500" seeds; the UI builds the M3 scheme in CIELAB (tone = L*), so contrast
  holds for every hue. Theme and accent preview app-wide while picked; Save sends all prefs in one PUT, and
  leaving Account without Save drops the edits.
- Deleting users and sources is deferred behind a 10 s Undo snackbar (no server support needed); dataset
  delete keeps its confirm click because it drops records and can answer 409.
- Desktop loopback uses an ephemeral port; Authelia (its oauth2-provider) accepts any port for a
  registered `http://127.0.0.1/callback` (RFC 8252 §7.3).
- Pub/sub: broker is app config, not part of the source (the per-source `kafka` channel draft is replaced by
  `pubsub`). At least once; ack/commit after the DB commit. `ApiException` and SQL data errors (22xxx/23xxx) are
  final → acked + recorded in source status; other SQL errors retry with 1→30 s back-off. Paused pubsub sources
  drop (ack) messages. No per-source rate limit on the broker path. Readiness ignores the broker.
  Pubsub sources must have identity in every mapping rule (native records are push-only).
- Shutdown order: HTTP drain (StopPreparing), Netty, then DI closes dependencies in reverse declaration order,
  so the broker consumer (declared after `Db`) stops before the pool. Stopping cancels the consumer coroutine.
  A message already being stored finishes (NonCancellable) and is acked. The rest of its batch goes back as RETRY. socketTimeout 60 s also bounds Flyway
  migrations and dataset deletes; raise it if one ever needs longer.

- UI: the home screen loads one query per dashboard card, because the list endpoint returns only id and label. Add a
  summary endpoint if the number of dashboards makes this slow.
- Home Assistant sensors are shown by `name`; `entity` stays as the stable id. Names of real sensors stay out of the repo,
  so the dashboard has no default sensor.
- UI changes are tried locally with real data before a push.
- UI: editing a source is a separate mode, so the pause switch cannot save a half-finished form.
- CI references no other repository until the repos share an organization (owner's rule, 2026-11-13). The chart
  output is no longer rendered in CI; check it by hand when `release.yaml` changes.

## Measured

- SC-004 **missed**: 8 parallel 30-day queries on 5 M records, p95 12 s (target 2 s); single query 2.3 s.
- SC-005 met: 480 records/s for 60 s, p95 8 ms.

Details: research.md D4. Not a release gate.

Planned (2026-12-29, branch `feature-17/authentik-plan`, `docs/authentik-plan.md`): Authentik replaces the user panel.
No user table: identity, role and teams come from the token, preferences and ownership are keyed by `sub`, dashboards
are shared with `statistics-team-*` groups. No transition mode. The web UI needs HTTPS (`statistics.<domain>`).

## Next steps

1. Readable Home Assistant names: `feature-26/sensor-names` here and `feature-24/sensor-units` in Statistics-UI, pushed,
   not merged. The UI overhaul and redesign before them are deployed. After the deployment: import
   `definitions/home-assistant.json` (it replaces the dashboard), choose the default sensor in the dashboard editor, wait
   for new measurements, then run the owner's one-time SQL that copies the names to the old records.
2. `feature-27/query-truncation-and-queue`: every query cut at 10 000 rows says so, a queue source for the OLED
   thermometer, a dashboard per room. Goes with Statistics-UI `feature-25/truncated-notice`.
3. Devices. OLED thermometer: PicoProjectsPythong `feature-4/oled-temperature-queue`, needs homelab-infra
   `feature-23/mon-home-ass-client-and-lan-queue` and its NATS password. LedMatrix and Epidemic stay on HTTP push and
   need their source tokens. All of them: flashing and a check on the hardware.
   MicroPython's `urequests` speaks HTTP/1.0, which the gateway refuses with 426.
4. Rooms: areas have to be set in Home Assistant, and mon-home-ass needs `HA_TOKEN` to read them.
5. Check in Prometheus that `/metrics` is scraped: `metrics: true` is set here and in the shared chart.
6. Manual UI run of spec 004 quickstart §4/§5 in the desktop app against a live backend (T078), including closing the
   window: it once crashed Xorg, `sun.java2d.xrender=false` is set since.
7. US5 channels: pub/sub is live on NATS JetStream; pull and gRPC only when a real producer exists.
