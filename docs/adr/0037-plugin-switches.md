# ADR-0037: How plugins are switched on and off

- Status: accepted (2026-12-13)
- Date: 2026-12-13

## Context

ADR-0035 has admins switch installed plugins on and off at runtime: an off plugin is not
offered, does not run, refuses a generation that needs it, and shows as off where it is
used, while nothing that uses it changes. Step 6b builds that. A few details are open.

## Decision

- **Stored in `plugin_setting`, kept in memory.** One row per switched plugin
  (`plugin_id`, `enabled`, `changed_by`, `changed_at`); no row means on. `PluginService`
  reads the table once, on first use, and keeps it; `switch` writes the row and reads the
  table again. The application runs as one instance, so no other copy needs telling.
- **One check, many callers.** `PluginService.isEnabled` and `requireEnabled` are the
  only test of a switch. A refusal is a `PluginOffException` ("<name> is switched off by an
  admin"), answered with HTTP 409 like a run already in progress.
- **What "not offered" means.** New sources, recipe targets and transforms are chosen
  only from plugins that are on: the forms leave off plugins out, and the API refuses one
  that a recipe or source did not already use. A recipe that already has an off target or
  transform keeps it, and can still be saved; the recipe page marks it "off". Lists that
  only name things (run histories, report labels, info) keep every loaded plugin.
- **What "does not run" means.**
    - A scheduled run of a source whose plugin is off is recorded with the new run status
      `SKIPPED`, its reason in the run's error; the schedule stays planned, so runs resume
      when the plugin is switched on.
    - Run now and uploads are refused with 409.
    - A generation is refused before it starts when its target, any transform in its chain
      or, with contacts on, its contact source is off. The Codeplug preview says it cannot be
      built, naming the plugin.
- **Required plugins cannot be switched off.** A plugin named in `dmr.plugin.required` is
  shown as required and its switch is disabled; the API answers 400.
- **No health per plugin.** Plugins have no health of their own, so the Plugins page shows
  each plugin's kind, version, on or off, required, and who switched it last. The plugin
  health indicator lists the plugins that are off.
- **Pages and API in the admin feature.** `/admin/plugins` and `PUT /api/admin/plugins/{id}`
  (`{"enabled": false}`) sit under the admin security rule (ADR-0036); the switch itself
  lives in the plugin feature.

## Consequences

- Switching a plugin off is safe to try: nothing is deleted or rewritten, and switching it
  on restores recipes and sources as they were.
- Scheduled feeds keep firing while their plugin is off and leave a skipped run each
  time, which shows in their run history; that makes the reason visible rather than silent.
- A second instance of the application would not see another instance's switch until it
  restarts; one instance is all the plan runs.

## Alternatives considered

- **Unplanning a source's schedule while its plugin is off.** No skipped runs to read, but
  nothing would say why a feed stopped, and switching on would have to replan every feed.
- **Reading `plugin_setting` on every check.** Always current across instances, but a query
  per plugin on every list and form for a table that changes a few times a year.
