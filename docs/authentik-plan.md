# Plan: Authentik as the identity provider for StatisticsService

Status: plan, nothing built. Standard: `general/04-backend` (Identity and roles). Related: Statistics-UI
`docs/authentik-plan.md`, mon-home-ass `docs/authentik-plan.md`, homelab-infra `docs/authentik.md`.

## Where we are

Spec 005 built OIDC sign-in against Authelia (dev compose). It differs from the standard in five places:

| Today (spec 005) | Standard | Change |
|------------------|----------|--------|
| Backend redeems the code, returns its own opaque session token | Backend accepts only bearer access tokens | Verify provider tokens on every request, drop the session token |
| PKCE verifier and state kept by the backend | Public client does PKCE itself | Move PKCE to the UI, remove the start and exchange endpoints |
| Roles app-managed in the user panel | Roles from the `groups` claim, `statistics-<role>` | Map groups to roles in one place, remove role editing |
| Users linked by verified e-mail, local accounts and passwords stay | Users keyed by `sub`, no passwords | Key users by `sub`, remove local sign-in |
| Client secret on the backend (`OIDC_CLIENT_SECRET`) | No secret for public clients | Remove it |

Spec 005 recorded these as decisions ("platform decides roles", "local accounts stay"). This plan reverses them, so
it needs a new spec (`speckit-specify`, spec 006) and a constitution bump before code. Ingestion is not touched:
source tokens (hashed, per source) stay as they are.

## Phase 0: Authentik side (homelab-infra)

1. Blueprint entries in `apps/authentik/release.yaml`: an OAuth2/OpenID provider `statistics`, client type public,
   PKCE required, signing key RS256, redirect URIs `http://statistics.home.arpa/` (web) and regex
   `http://127.0.0.1:.*/callback` (desktop loopback), scopes `openid profile email groups`.
2. A scope mapping `groups` that puts the user's group names in the `groups` claim, and an `aud` equal to the client ID.
3. Groups `statistics-admin`, `statistics-editor`, `statistics-viewer`. Bind the application to them so users
   outside the groups cannot sign in at all.
4. Access token lifetime 15 minutes, no refresh token for the web client.
5. Extend `docs/authentik.md` with "An app with its own OIDC login" next to "Another app behind the login".
6. Dev: replace the Authelia compose with an Authentik compose or a mock issuer that serves the same claims.

## Phase 1: Backend (spec 006)

1. Ktor `jwt` authentication with the existing `java-jwt` and `jwks-rsa`: signature via JWKS, `iss`, `aud`, `exp`,
   `nbf`. JWKS cached with a refresh on unknown `kid`.
2. One `GroupsToRole` function maps `statistics-*` groups to admin, editor, viewer. No group means 403. No token or
   a bad token means 401. Both use the shared error body.
3. Users table keyed by `sub`: migration V3 moves existing OIDC users (issuer and subject columns already exist),
   links local users once by verified e-mail, then drops the password column. Prefs and shares reference `sub`.
4. Transitional flag `AUTH_MODE=oidc|both`: `both` keeps the old session token working for one release so the UI can
   move first. Remove the flag and all session code afterwards.
5. Remove: code exchange, `/auth/oidc/start`, session store, `ADMIN_EMAIL` and `ADMIN_PASSWORD` bootstrap, local
   password routes, user-panel role editing endpoints. `GET /auth/config` becomes issuer, client ID and scopes.
6. Tests: extend the in-test fake provider to sign access tokens with `groups`. Cases: expired, wrong audience,
   wrong issuer, unknown group, no group, role change on the next token, `sub` as identity.

## Phase 2: Cutover

1. Deploy backend with `both`, deploy the new UI, check the manual quickstart sections, then switch to `oidc`.
2. Break-glass: `akadmin` in Authentik. The platform has no local admin any more.
3. Delete the Authelia files, the old env keys and the Vault `OIDC_CLIENT_SECRET`.
4. Update README, `api-v2.md`, `.devops/k8s` env and PROJECT-STATUS.

## Risks and open points

- User preferences and shares must survive the move to `sub`: dry-run the V3 migration on a dump first.
- Desktop redirect URI uses a random loopback port: confirm Authentik's regex matching mode accepts it.
- Group changes take effect on the next token, so up to 15 minutes. Acceptable for this app.
- Prometheus scraping and health routes stay unauthenticated, as now.
