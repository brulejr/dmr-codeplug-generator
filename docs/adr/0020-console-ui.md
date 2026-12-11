# ADR-0020: The console UI, ported from the homelab apps

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context

The owner wants this application to look and behave like their other homelab apps,
`iot-pipeline` and `group-notify-manager`, so the homelab stays consistent. Those two share
one console frame: Bootstrap 5.3, Bootstrap Icons, a dark sidebar, a sticky top bar, a
light/dark toggle, toasts, a confirm dialog in place of the browser's prompt, and times shown
in the browser's own zone. They are Thymeleaf apps on htmx 2; this one uses JTE and htmx 4
(ADR-0003), whose events, defaults and inheritance rules differ. Step 1c (PLAN.md §12) ports
the frame. This ADR records how.

## Decision

1. **Same libraries and versions** as the homelab apps: the WebJars `org.webjars:bootstrap`
   5.3.8 and `org.webjars.npm:bootstrap-icons` 1.13.2, served without versions through
   `webjars-locator-lite`.
2. **Own files under `/assets/`**: `console.css`, `console.js` and `favicon.svg`. The CSS is the
   shared frame copied from the homelab apps (the variables, the sidebar, the top bar, cards,
   KPI cards, tables, filter bar, empty states, `dl.props`, status dots, the avatar and user
   menu), without their app-specific parts. `/css/app.css` is removed, and the security rules
   permit `/assets/**` in place of `/css/**`.
3. **The frame is one JTE template**, `layout.kte`, taking the page title, the active nav
   entry, the signed-in user and the content.
    - Sidebar sections: Overview (Dashboard), Data (Pool, Sources), Account (Profile), and
      System (Health, Info) for admins only.
    - Top bar: page title, a global loading spinner, a "Local login" badge when the user did
      not sign in through Authelia, the theme toggle, and a user menu: avatar initial, user
      name, e-mail, an Admin badge, Profile, and Sign out.
    - Sign out stays a POST form with the CSRF token, never boosted: with OIDC the logout
      ends at Authelia, on another origin.
4. **htmx 4 port** of the frame's behaviour:

    | htmx 2 (homelab apps)                | htmx 4 (here)                                                                               |
    | ------------------------------------ | ------------------------------------------------------------------------------------------- |
    | `hx-boost="true"` inherits           | `hx-boost:inherited="true"` on `<body>` (no implicit inheritance)                           |
    | `htmx:configRequest`                 | `htmx:config:request`; headers in `detail.ctx.request.headers`                              |
    | `htmx:confirm`, `issueRequest(true)` | `htmx:confirm`, `detail.issueRequest()` / `dropRequest()`; question in `detail.ctx.confirm` |
    | `htmx:responseError`                 | `htmx:response:error`; status in `detail.ctx.response.status`                               |
    | `htmx:sendError`                     | `htmx:error`                                                                                |
    | `htmx:beforeSwap` (`boosted`)        | `htmx:before:swap`; a page change targets `document.body`                                   |
    | 4xx/5xx not swapped (default)        | `noSwap: [204, 304, "4xx", "5xx"]` in the `htmx-config` meta                                |

    htmx 4 swaps error responses by default; the `noSwap` setting restores htmx 2's behaviour,
    so an error page never lands inside a fragment. An element that wants an error response
    (a form answering 422, say) can still ask with `hx-status:422`, which htmx 4 checks before
    the `4xx` pattern. Errors show as a toast, worded as in `group-notify-manager` (stale page,
    not allowed, no longer exists, server error, server not answering).

5. **CSRF for htmx** as in `group-notify-manager`: the token is in two `<meta>` tags and
   `console.js` adds it as a header to every htmx request. Forms keep their hidden token field
   so they also work without JavaScript. A 403 caused by a missing or stale token carries
   `X-Dmr-Denied: csrf`, so the toast can say "reload the page" rather than "not allowed".
6. **An expired session during an htmx request** gets `401` with `HX-Redirect` to the login,
   instead of the login page being swapped into a fragment. htmx 4 follows `HX-Redirect`
   before it looks at the status. (This was a known limit of step 0b.)
7. **Notices are toasts.** A response may carry a toast out of band
   (`hx-swap-oob="beforeend:#toasts"`, the `toast` template): a saved profile, a finished
   upload. Confirmations use the frame's `#confirm` dialog through `hx-confirm`.
8. **Times** are rendered as `<time datetime="…">` with the UTC text as a fallback, and
   `console.js` shows them in the browser's zone, as a date and time or relative ("5 minutes
   ago").
9. **Dashboard at `/`** instead of the redirect to `/profile`: counts for the pool and the
   user's sources, the latest runs, the loaded plugins, and a prompt when the profile lacks a
   callsign or DMR ID. It is a view-only feature, `dashboard`, with a `@Configuration`, a
   `DashboardService` that reads the catalog, ingest, account and plugin services, and a
   `DashboardViewController`. It has no settings or state of its own, so it has no `*Datafill`,
   REST controller, health indicator or info contributor; the features it reads report their
   own.
10. **Own login page** for local login (`/login`, a centred card in the console style) in
    place of the page Spring Security generates; it shows "signed out" and "wrong user name or
    password". The OIDC mode has no page of its own: Authelia is the login page.
11. **Error pages** use the frame: a centred card with the status, a sentence that fits it, and
    a button back to the dashboard. A 403 for a user outside the operator group (who cannot
    use the frame's navigation) keeps the plain wording of step 0b.

## Consequences

- The app looks and behaves like the other homelab consoles, in light and dark.
- Pages written from now on use the frame's classes (`page-header`, `card`, `kpi`,
  `filter-bar`, `console-empty`, `dl.props`) rather than their own CSS.
- `console.css` and `console.js` are copies, not a shared library: a change to the homelab
  frame has to be made in each app. That matches how the two homelab apps share it today.
- Bootstrap's JavaScript bundle and icon font are about 250 kB more per first page load,
  cached afterwards.
- The "error responses are not swapped" rule lives in the browser. The automated test can
  only check that every page carries the setting; the behaviour itself is a manual check.

## Alternatives considered

- **Keep the plain CSS of steps 0b and 1b.** Rejected: the owner asked for the homelab look.
- **Load htmx 4's `htmx-2-compat` extension** and copy the homelab script unchanged. Rejected:
  it brings back htmx 2's event names but is meant for migrating, and the script is short
  enough to port.
- **Leave htmx 4's default of swapping error responses**, and have every error answer with
  `HX-Reswap: none`. Rejected: it has to be remembered on every error path (Spring's error
  page, security filters, exception handlers); one client setting covers them all.
- **Put the dashboard in the `web` package.** Rejected: views belong to feature packages
  (CONVENTIONS.md); `web` stays cross-cutting setup.
