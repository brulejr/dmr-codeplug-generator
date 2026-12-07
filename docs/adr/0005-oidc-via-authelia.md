# ADR-0005: Log in with OIDC, using the homelab Authelia as provider

- Status: accepted
- Date: 2026-12-07

## Context
The production stack already sits behind Traefik and Authelia (`docker/prod`). The plan
had suggested Keycloak for OIDC. Users are few (ADR-0004), and the owner wants no
passwords stored in the app.

## Decision
- The app is an OIDC client (`spring-boot-starter-oauth2-client`) of Authelia. Scopes:
  `openid profile email groups`. Issuer URL, client id and secret come from the
  environment through `AccountDatafill`.
- The Traefik route to the app has no Authelia forward-auth middleware; the app does
  its own login, so the session and roles are the app's. `/actuator/health` is
  anonymous.
- Accounts are keyed by issuer and subject and created on first login. The `groups`
  claim maps to roles: `dmr.account.operator-group` is required to log in,
  `dmr.account.admin-group` adds `ROLE_ADMIN`.
- In `dev` and `docker/local`, a `local-login` profile uses form login with two users
  defined in `AccountDatafill` (operator and admin). Startup fails if `local-login` and
  `prod` are both active.
- Tests use Spring Security's `oidcLogin()` support.

## Consequences
- No Keycloak service in any compose stack.
- The real OIDC path is exercised only on the homelab until a local provider is added
  (backlog).
- The client registration in Authelia is managed in the homelab Ansible, outside this
  repository.

## Alternatives considered
- **Trust Authelia forward-auth headers** (`Remote-User`, `Remote-Groups`): simplest,
  but safe only if the app is unreachable except through Traefik.
- **Form login in the app:** stores passwords; a second set of credentials for users.
- **Keycloak:** a whole extra service for a handful of users.
