# ADR-0036: How the admin pages are built

- Status: accepted (2026-12-13)
- Date: 2026-12-13

## Context

Step 6a adds the admin Users, Schedules and Retention pages planned in ADR-0035. They only
read data that other features own: accounts, shared sources and their runs, and the
generation feature's artifacts and purge. A few details are left open by the plan.

## Decision

- **A view-only `admin` feature.** `AdminService` reads through `IngestService` and
  `GenerationService`; `AdminController` (`/api/admin/...`) and `AdminViewController`
  (`/admin/...`) serve JSON and pages. Like the dashboard (ADR-0020), it has no settings and
  no state of its own, so no `*Datafill`, health indicator or info contributor.
- **One query for Users.** `AdminRepository` lists accounts with how many recipes, private
  sources ("imports") and generation runs each owns, in one SQL statement with counting
  subqueries, rather than a count method added to three features' repositories.
- **Admin role in the security rules.** `/admin`, `/admin/**` and `/api/admin/**` need
  `ROLE_ADMIN`; anyone else gets 403. The sidebar's admin-only section is renamed from
  "System" to "Admin" and gains Users, Schedules and Retention beside Health and Info.
- **Next runs from the cron expressions.** A schedule's next run is computed from its cron
  expression in `dmr.ingest.schedule-zone`, the zone the scheduler uses. A disabled source
  still shows its schedule, marked disabled.
- **The last purge is kept in memory.** `GenerationService` remembers the time and count
  of the last purge since the application started; after a restart the page says none has
  run yet. The purge's cron moves to a constant, `GenerationPurge.CRON`, so the page can
  show the next run (server time zone, as `@Scheduled` uses).
- **ZIPs counted on the volume.** The Retention page counts the `.zip` files under
  `dmr.generation.artifact-dir` and adds up their sizes, so it shows what is on disk, not
  what the database expects.

## Consequences

- The admin feature can be removed without touching the data it shows.
- The last purge is lost on restart; a table for it would be more than the page needs.
- Walking the artifacts directory costs one directory scan per page view; with a 7-day
  retention there are few files.

## Alternatives considered

- **Counts through each feature's service.** Cleaner boundaries, but three new repository
  methods for one read-only page.
- **Storing purge runs in the database.** Survives restarts, but adds a table and
  migration for a single "last purge" line.
