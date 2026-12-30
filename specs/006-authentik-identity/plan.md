# Implementation Plan: Identity from Authentik tokens

**Spec**: [spec.md](./spec.md) | **Contract**: [contracts/api-v3.md](./contracts/api-v3.md) |
**Cutover**: [quickstart.md](./quickstart.md) | **Background**: [docs/authentik-plan.md](../../docs/authentik-plan.md)

**Stack**: Kotlin 2.4, Ktor 3.6, Exposed, Flyway, PostgreSQL, `java-jwt` and `jwks-rsa`. No new dependency.

## Constitution check

Constitution 3.0.0 (this feature) moves roles to the provider and requires one. Principle II is met by `/api/v3`,
principle III by integration tests over the real module with signed tokens.

## Design

| Part | Where |
|------|-------|
| Token verification, JWKS cache, 503 on an unreachable provider | `service/Oidc.kt` |
| Claims to principal, 403 without a role | `service/AuthService.kt` |
| Groups to role and teams, the only place that knows the names | `model/User.kt` |
| Provider and local-user configuration | `config/AuthConfigLoader.kt` |
| Preferences by `sub` | `repository/UserPrefsRepository.kt` |
| Owner by `sub`, sharing by group, `canEdit` | `repository/DefinitionRepository.kt`, `service/DefinitionService.kt` |
| Schema | `db/migration/V3__token_identity.sql` |

## Decisions

- **Ktor's `bearer` provider instead of `ktor-server-auth-jwt`** (deviates from `kotlin/04-ktor`): in Ktor 3.6 the JWT
  provider catches every exception from its verifier and validator, so the 403 for a missing role and the 503 for an
  unreachable issuer would both become 401 and the UI would loop through sign-in. `bearer` lets them reach StatusPages
  and allows key fetches on `Dispatchers.IO`.
- **V3 only adds.** `users`, `auth_tokens`, `dashboard_shares` and `owner_id` stay for one release, so the previous image
  can be rolled back to. A later migration drops them.
- **The provider is contacted on first use**, not at startup: ingestion runs while Authentik is down.
