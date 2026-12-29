# Feature Specification: Identity from Authentik tokens

**Feature Branch**: `feature-18/authentik-tokens` | **Created**: 2026-12-29 | **Status**: Implemented, not deployed

**Input**: "No user table; redesign it to fit Authentik." Replaces the accounts of spec 004 (US4) and the sign-in of
spec 005. Constitution 3.0.0.

## Clarifications (2026-12-29)

- Q: Does the platform keep users? → A: no. Identity, role and teams come from the access token on every request.
- Q: Whom can a dashboard be shared with? → A: `statistics-team-*` groups of the provider. Without a user table there
  is no list of people to pick from.
- Q: Accept old sessions during the move? → A: no. Backend and UI are released together.
- Q: What about existing accounts? → A: they cannot be linked to provider identities. Dashboards, sources, datasets and
  records stay; dashboard owners, shares with people and preferences do not carry over.

## User scenarios

1. **Sign in (P1)**: a person with a role group signs in at the provider and uses the app with that role.
   Someone without a role group is told that they have no access.
2. **Share with a team (P1)**: an editor sets a dashboard to `groups` and picks teams. Team members see it, others do not.
3. **Change a role (P2)**: an admin changes groups at the provider. The next token carries the new role.
4. **Keep preferences (P2)**: preferences follow the person across devices and survive a changed name or e-mail.
5. **Devices (P1)**: source tokens and `/api/v2/ingest` work exactly as before.

## Requirements

- **FR-001**: Every user route except `GET /auth/config` requires a bearer token whose signature, issuer, audience,
  expiry and not-before are valid. Otherwise 401 with the shared error body.
- **FR-002**: The role comes from `statistics-admin|editor|viewer`; the highest one wins. None gives 403. Teams come from
  `statistics-team-*`. Every other group is ignored.
- **FR-003**: The platform stores no name, e-mail, password, role or session. It stores `sub` only as the key of
  preferences and as dashboard owner.
- **FR-004**: Shares accept only `statistics-team-*` names, at most 50.
- **FR-005**: `GET /dashboards/{id}` tells the caller whether they may edit it (`canEdit`).
- **FR-006**: An unreachable provider gives 503, never 401, so clients do not loop through sign-in.
- **FR-007**: The service does not start without a provider. Only the local profile file can replace it with a fixed
  user; no environment variable can.
- **FR-008**: User routes move to `/api/v3`; `/api/v2/ingest/{sourceId}` stays.
- **FR-009**: The migration keeps all definitions and records, and the previous image still starts on the new schema.

## Success criteria

- **SC-001**: A role change is visible within one token lifetime (15 minutes).
- **SC-002**: No device or collector needs a change.
- **SC-003**: The database holds no credential of a person once the clean-up migration has run.
