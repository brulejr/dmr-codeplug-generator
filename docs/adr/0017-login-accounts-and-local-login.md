# ADR-0017: How login, accounts and local login are built (step 0b)

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context
ADR-0005 settled OIDC through Authelia, with form login for development. Step 0b had to
decide how the two modes are selected, when Authelia is contacted, where accounts are
created, how a user outside the operator group is refused, how API tools such as Bruno
authenticate locally, and how much health and info show anonymously.

## Decision
- **Mode switch:** `dmr.account.login-mode` is `oidc` (default) or `local`. The
  `local-login` profile sets `local`. The `dev` profile includes `local-login` (a
  profile group), and `bootRun` uses `dev` unless `SPRING_PROFILES_ACTIVE` is set. Each
  mode has its own `@ConditionalOnProperty` security configuration.
- **Guard:** an `EnvironmentPostProcessor` (`LoginModeGuard`) stops startup when local
  login (the profile or the property) meets the `prod` profile. It runs before any bean
  exists, so the failure is immediate and has one clear message.
- **Authelia contact is lazy:** issuer, client id and secret are checked at startup.
  The discovery document is fetched on the first login and cached; a failed fetch is
  retried on the next login. The app starts, and its health is UP, while Authelia is
  down. PKCE is required.
- **Roles and refusal:** `AccountOidcUserService` maps the `groups` claim (ID token or
  user info): the operator group gives `ROLE_OPERATOR`, plus the admin group
  `ROLE_ADMIN`. Without the operator group the login fails with error `not_operator`,
  no account is created, and the failure handler answers 403 rather than sending the
  user back through Authelia in a loop.
- **Accounts** are created or refreshed on each login (OIDC user service, or the form
  login success handler). A session that never passed a login page (HTTP Basic) gets its
  account on first use. Local users have issuer `local`.
- **Local login** has form login for the browser and HTTP Basic for API tools (Bruno),
  with the two users and their passwords from `.env`. Not available in production.
- **Unauthenticated requests:** `/api/**` answers 401; pages redirect to the login.
  These are default entry points, so Spring's generated form-login page stays on.
- **Actuator:** `/actuator/health` is public but shows details only to operators;
  `/actuator/info` needs the operator role.
- **Profile form validation** runs in the controller, not through `@Valid`: Spring skips
  Bean Validation when a field fails to convert, which would hide the other errors.
- **The `web` package** holds the page context (user, CSRF token) for the layout, error
  pages for browsers, and the start page, which redirects to the profile until a
  dashboard exists.

## Consequences
- An Authelia outage stops new logins only; running sessions and health are unaffected.
- The production login path is tested with `oidcLogin()` and a faked provider, not
  against Authelia; the homelab check stays manual (backlog: a local OIDC provider).
- Bruno works only against local login; production API access needs a browser session.

## Alternatives considered
- **Spring Boot's `spring.security.oauth2.client.*` properties:** discovery at startup
  (the app would not start without Authelia), and configuration outside `*Datafill`.
- **`@Profile` on the security configurations:** the property also lets a test or a
  deployment choose the mode without profile side effects; the guard covers both.
- **Refusing non-operators at request time only:** they would get an account row.
