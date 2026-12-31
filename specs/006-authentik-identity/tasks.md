# Tasks: Identity from Authentik tokens

## Backend

- [x] T001 Constitution 3.0.0
- [x] T002 Token verification and principal (`Oidc.kt`, `AuthService.kt`, `User.kt`)
- [x] T003 Configuration: provider required, local user only from the profile file
- [x] T004 V3 migration, preferences by `sub`, sharing by group, `canEdit`
- [x] T005 `/api/v3` routes; accounts, sessions, passwords and code exchange removed
- [x] T006 Tests: refused tokens, roles, teams, preferences, 503, local profile, migration from V2
- [x] T007 `release.yaml`, README, `.docs`, contract; Authelia compose removed

## Frontend (Statistics-UI, `feature-14/authentik-sign-in`)

- [x] T008 PKCE, authorize URL, code exchange, sign-out at the provider
- [x] T009 Bearer token in memory, sign-in again on 401, "no access" state on 403
- [x] T010 One sign-in button; password form, password change and users screen removed
- [x] T011 Sharing with teams, Edit follows `canEdit`

## Cutover (quickstart.md)

- [x] T012 homelab-infra client merged, owner in `statistics-admin`
- [x] T013 Dump taken, V3 tried on a copy
- [ ] T014 Backend and UI deployed and checked on the web (done); sign-in in the desktop app is left
- [ ] T015 One release later: a migration drops the old tables (`feature-28/drop-account-tables`), unused Vault keys removed
