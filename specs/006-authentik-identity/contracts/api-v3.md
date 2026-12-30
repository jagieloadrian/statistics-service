# Contract: Platform API v3

Base path `/api/v3`, JSON only, Swagger UI at `/api/v3/swagger`. Definition bodies:
[definition-format.md](../../004-universal-stats-platform/contracts/definition-format.md).

**Breaking changes against v2**: accounts, passwords and sessions are gone (`/auth/login`, `/auth/logout`, `/auth/oidc*`,
`/me/password`, `/users*`), `/me` and `/auth/config` have new shapes, shares hold groups instead of user ids, dashboard
visibility `users` is now `groups`. The v2 user routes are removed.

**Unchanged**: `POST /api/v2/ingest/{sourceId}` and pub/sub, see
[api-v2.md](../../004-universal-stats-platform/contracts/api-v2.md#ingest).

**Auth**: every route except `GET /auth/config` needs `Authorization: Bearer <access token>` from the provider.

| Status | Meaning |
|--------|---------|
| 401 `unauthorized` | no token, or signature, issuer, audience, expiry or not-before is wrong: sign in again |
| 403 `forbidden` | valid token without a role group, or the role does not allow the call |
| 503 `unavailable` | the provider cannot be reached to verify tokens (`Retry-After`): try later, do not sign in again |

**Errors**: `{"error": "<code>", "message": "<human text>", "details": [ … ]}`, also 400, 404, 409.

## Identity

| Method + path | Role | Notes |
|---------------|------|-------|
| `GET /auth/config` | public | `{"oidc": {"issuer", "clientId", "scope"}, "pubsub": {"broker", "address"}}`; no `oidc` means the local profile: send requests without a token; `pubsub` omitted when `BROKER=none` |
| `GET /me` | any | `{sub, email?, name, role, teams, prefs}`; all but `prefs` come from the token |
| `PUT /me/prefs` | any | `{timeZone, units, theme, accent, language: "system"\|"pl"\|"en", homeDashboard, favourites}` → same body as `GET /me` |

Groups: `statistics-admin`, `statistics-editor`, `statistics-viewer` give the role, `statistics-team-<name>` the teams.

## Query

### `POST /query` — any role (viewer: only datasets used by dashboards visible to them)

```json
{
  "dataset": "temperature",
  "measures": [ { "field": "temperature", "agg": "avg", "as": "temp" },
                { "field": "humidity", "agg": "max" } ],
  "filter": { "device": ["pico-1", "pico-2"] },
  "groupBy": ["device"],
  "from": "2026-10-26T00:00:00Z", "to": "2026-10-27T00:00:00Z",
  "bucket": "auto", "maxPoints": 1000
}
```

| Field | Rules |
|-------|-------|
| `measures[].field` | declared measure, calculated measure, or `ts` (min/max/first/last only) |
| `measures[].agg` | `count`, `sum`, `avg`, `min`, `max`, `first`, `last`, `at_max`, `at_min` (+ `by`: measure whose max/min selects the row). Omitted with `bucket: "raw"` = plain value; otherwise default `avg` (number), `last` (boolean/text). |
| `as` | column name; default `<field>_<agg>` or `<field>` |
| `filter` | dimension → allowed values (OR within, AND across) |
| `groupBy` | dimensions; one series per distinct combination |
| `from`/`to` | ISO-8601 instants; or `"range": {"last": "P1D"}` (relative to now). Widget definitions never store these — the frontend fills them from the dashboard time range |
| `bucket` | `raw` (no aggregation), `none` (one row per series), `auto`, or `1m` `5m` `10m` `30m` `1h` `6h` `1d`; buckets aligned to UTC |
| `maxPoints` | used by `auto` (default 1000); `raw` returns at most 10 000 rows per query (cut → `truncated: true`) |

Response:

```json
{
  "bucket": "5m",
  "series": [
    { "dims": { "device": "pico-1" },
      "columns": ["ts", "temp", "humidity_max"],
      "rows": [ ["2026-10-26T00:00:00Z", 21.3, 40.1], … ] }
  ],
  "truncated": false
}
```

`ts` column is the bucket start (absent for `bucket: "none"`). Unknown
dataset/field/dimension → 400 naming it.

### `GET /datasets/{id}/dimensions/{dim}/values?search=&limit=50&offset=0`

`[{"value": "5", "firstSeen": "…", "lastSeen": "…", "count": 132}]`,
ordered by `lastSeen` desc.

## Definitions

| Method + path | Role | Notes |
|---------------|------|-------|
| `GET /datasets`, `/sources`, `/dashboards` | dashboards: all roles (filtered by visibility); datasets: admin, editor (to build widgets); sources: admin | list `{id, label/title, updatedAt}` |
| `GET /{kind}/{id}` | as above; a viewer may get a dataset used by a dashboard visible to them | full document; a dashboard also carries `canEdit` for the caller, which is not part of the definition and must not be sent back |
| `PUT /{kind}/{id}` | datasets, sources: admin; dashboards: owner editor or admin | upsert; validated against format + references; dataset change removing/renaming a referenced name → 409 with `details` = widget refs, unless `?force=true` |
| `DELETE /{kind}/{id}` | same as PUT | dataset with sources/widgets referencing it → 409 unless `?force=true`; records of a deleted dataset are deleted |
| `POST /sources/{id}/credential` | admin | rotate; returns `{"token": "…"}` once, previous token invalid immediately |
| `GET /sources/{id}/status` | admin | `{state, lastRecordAt, accepted:{hour,day}, rejected:{hour,day}, rejections:[{at, reason, excerpt}]}` |
| `POST /sources/{id}/mapping-test` | admin | body `{payload, mapping?}` → `{records:[…], errors:[…]}`; stores nothing |
| `GET`/`PUT /dashboards/{id}/shares` | owner editor or admin | `{"groups": ["statistics-team-family"]}`, at most 50, only `statistics-team-*` (used when `visibility = "groups"`); dashboards without owner (imported or from before v3) are admin-only |
| `GET /export` | admin (everything), editor (dashboards visible to them + the datasets they use, no sources) | bundle |
| `POST /import` | admin | bundle → 200 `{"created": n, "updated": m, "errors": []}`; any invalid document → 400 with the same shape, `errors` listing every problem, nothing stored |
