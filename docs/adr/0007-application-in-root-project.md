# ADR-0007: The application stays in the root project; plugins are subprojects

- Status: proposed
- Date: 2026-12-07

## Context
`PLAN.md` §5.4 originally put the application in an `app/` module. `STACK.md` and the
scaffold keep it in the root project's `src/`, with `plugin-api/` and `plugins/` as
subprojects. The two disagreed.

## Decision
Keep the application in the root `src/`. Add `plugin-api` and each `plugins/<id>` as
subprojects in `settings.gradle.kts`. Shared build logic for subprojects (Kotlin, Java
toolchain, test setup, license header) goes in a convention plugin under
`buildSrc/` (or an included `build-logic/` build) rather than being repeated.

## Consequences
- Matches `STACK.md`, the Dockerfile, the scripts and the existing paths.
- The root build file configures both the Boot app and, through the convention plugin,
  the subprojects.

## Alternatives considered
- **Move the app to `app/`:** a cleaner symmetric layout, but it changes paths the
  scaffold, Docker build and `STACK.md` rely on, for no functional gain.

## Amendments
- 2026-12-10: the shared build logic is an included `build-logic/` build with the
  convention plugins `dmr.kotlin-conventions` and `dmr.spring-conventions` (ADR-0016).
