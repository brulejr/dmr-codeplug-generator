# ADR-0035: Sharing and the admin screens

- Status: accepted (2026-12-13)
- Date: 2026-12-13

## Context

M6 covers what PLAN.md §2 gives each role beyond building codeplugs: operators share
recipes and imports read-only with other users (§6, §8), and admins switch plugins on and
off, see schedules and see users (§9). Artifact retention, also in M6's row, was built in
step 1g: a daily job removes ZIPs older than `dmr.generation.retention` (default 7 days)
and marks their runs `EXPIRED`, with a test. Roles come from Authelia groups (ADR-0017), so
the app cannot grant or take them away.

The owner settled the scope on 2026-12-13:

- a shared recipe can be viewed and copied, not generated from as it stands;
- plugins are switched on and off at runtime, from the admin screens;
- the Users screen lists accounts; it does not block or delete them;
- items are shared with named users only, not with everyone.

## Decision

**Steps.** Four, each its own branch and pull request:

- **6a, admin area.** An `admin` feature with admin-only pages under `/admin`, linked from
  an Admin section in the sidebar that operators do not see:
    - _Users_: each account's username, callsign, DMR ID, role, first and last login, and
      how many recipes, imports and generations it has. Read-only.
    - _Schedules_: every shared source with its plugin, cron schedule, next run, last run
      and its result, linking to the source's page, where the schedule is edited (step 3b).
    - _Retention_: the retention period, the ZIPs on the volume and their total size, and
      when the purge last ran.
    - The same data as JSON under `/api/admin/...`, admin only.
- **6b, plugins on and off.** A `plugin_setting` table (`plugin_id`, `enabled`,
  `changed_by`, `changed_at`); no row means on. The admin Plugins page lists every plugin
  with its kind, version, health and a switch. A plugin that is off:
    - is not offered for new sources, recipe targets or transforms;
    - does not run: a scheduled source run is skipped and recorded as skipped, "Run now" and
      uploads are refused;
    - makes a generation that needs it fail up front (HTTP 409), naming the plugin;
    - stays in recipes and sources, which show it as off, so switching it on again restores
      them unchanged.

    `dmr.plugins.<id>.enabled=false` still removes a plugin from the application entirely;
    the switch is for plugins that are installed. A required plugin (`dmr.plugin.required`)
    cannot be switched off.

- **6c, sharing imports.** `source_share (source_id, account_id)`. The owner of a private
  source shares it with users picked by username, from accounts that have logged in at
  least once, and can take it back. A user it is shared with:
    - sees it in the sources list as "shared by <username>", read-only: no upload, edit,
      run or delete;
    - sees its records in the pool and can select them in recipes, as private records of
      that source. The owner's pool edits and hidden records stay the owner's: the user
      sees the records as the source last delivered them, under their own edits.
    - loses them when the share is taken back or the source deleted; a recipe that selected
      them then selects nothing from that source, and its preview and report say so.
- **6d, sharing recipes.** `recipe_share (recipe_id, account_id)`, picked the same way. A
  user it is shared with:
    - sees it in a "Shared with me" list beside their recipes;
    - opens it read-only: its selection, transforms, targets and Codeplug preview. The
      preview is built with the viewer's own visibility: only the sources the viewer can
      see, under the viewer's pool edits. Nothing private of the owner's shows unless it is
      shared with the viewer;
    - can copy it into their own recipes. The copy takes the selection, transforms, targets
      and their settings, but not uploaded base files (a base codeplug carries its owner's
      radio settings) and not sources the copier cannot see; the copy's page lists what was
      left out. Later edits to either recipe do not reach the other;
    - cannot generate from it as it stands; generating is done from the copy, with the
      copier's own callsign and DMR ID.

**Isolation.** Every query that reads private data keeps its owner condition, extended
with the share tables only where this ADR says. Each step's tests include a second user
who can see nothing of the first's that is not shared with them.

## Consequences

- Friends can start from the owner's recipes and imports without either side's data
  leaking: pool edits, base files, profiles and generations stay private.
- A shared recipe's preview can differ between owner and viewer, because each sees their
  own pool. That is deliberate: the viewer's copy will generate from the viewer's pool.
- Switching a plugin off never deletes data, so it is safe to try.
- Users cannot be blocked or deleted from the app; that is done in Authelia (removing the
  operator group stops their logins, ADR-0017). Their data stays until removed by hand.

## Alternatives considered

- **Generating from a shared recipe as it stands.** Always current, but the run would mix
  the owner's recipe with the viewer's pool and profile, and the owner's edits could
  change a friend's codeplug without notice. Copying makes the friend's codeplug theirs.
- **Sharing with everyone.** Fewer clicks, but the plan's audience is a few friends;
  naming each keeps sharing deliberate.
- **Plugins on and off by property only.** Needs a restart and a config change for each
  switch; kept as the way to remove a plugin entirely.
- **Blocking or deleting users in the app.** Duplicates what Authelia already does for
  access; deletion with data can come later if needed.
