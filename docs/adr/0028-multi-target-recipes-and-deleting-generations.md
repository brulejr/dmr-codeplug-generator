# ADR-0028: Recipes with several targets, and deleting generations

- Status: accepted (2026-12-12)
- Date: 2026-12-12
- Deciders: owner, Claude

## Context

The point of the application is that one recipe, a single "pattern" of repeaters,
channels, zones and names, serves every radio the owner has (owner, 2026-12-12). The plan
gave each recipe one target plugin and device profile (§6.1, ADR-0009), so a second radio
meant a second, duplicated recipe that drifts from the first.

Generations can only be removed by deleting their recipe (the runs are kept even then) or
by the retention purge, which removes the ZIP but keeps the row. The owner wants to remove
a generation on its own.

The owner placed both after the feeds, as steps 3e and 3f (2026-12-12).

## Decision

1. **A recipe has one or more targets**, each a target plugin with one of its device
   profiles, in an order the owner chooses; a pair appears once. Selection, expansion,
   transforms and the contact filter belong to the recipe and are shared by every target.
   What depends on the radio is applied per target: the device profile's limits (fit to
   device, M4) and the contact cap (ADR-0025).
2. **Storage:** a `recipe_target` table (`recipe_id`, `position`, `target_plugin_id`,
   `device_profile_id`) replaces the two target columns of `recipe`; a migration moves each
   recipe's target into it. `generation_run` gains `target_plugin_id` and
   `device_profile_id`, filled for existing runs from their recipe snapshot.
3. **Generate starts one generation per target** (owner, 2026-12-12), side by side: each
   has its own progress, report and ZIP, and one radio's failure does not affect the
   others. Each target row of the recipe page can also be generated on its own. The
   Generations list shows each run's device.
4. **Deleting a generation:** the owner deletes their own finished run (succeeded, failed
   or expired) from its page or the Generations list, with a confirmation; its ZIP goes
   with it. A queued or running generation cannot be deleted, and nobody deletes another
   user's.

## Consequences

- A recipe edit applies to every radio at once; a radio that needs something different
  (shorter names, fewer channels) gets it from its device profile, and from per-target
  settings if M4 shows they are needed.
- The recipe API changes shape (`targets` replaces `targetPluginId` and
  `deviceProfileId`); the Bruno requests follow.
- Generating a recipe with three targets reads the pool three times; at the pool's size
  that is a few seconds, and the runs share the generation limit (§5.7).

## Alternatives considered

- **One ZIP with a folder per target:** a single download, but one failing radio fails
  them all, and the report mixes radios (owner chose one run per target).
- **Copying a recipe per radio:** what the plan allowed; the copies drift.
- **Per-target overrides of selection or transforms now:** not needed yet; M4 decides.

## Amendments

- 2026-12-12, step 3e (implementation; no decision changes): `DELETE /api/generations/{id}`
  (204; 404 for another user's; 409 while queued or running) and a Delete button on each
  finished row of the Generations list and the recipe page, and on a finished
  generation's page, each with a confirmation. The run's folder under
  `dmr.generation.artifact-dir` goes with it. From a list the row disappears with a
  "Generation deleted" notice; from the generation's page the browser returns to the list.
- 2026-12-12, step 3f (implementation; no decision changes):
  - Migration V8 creates `recipe_target` (positions from 0, a target once per recipe),
    moves each recipe's target into it, and drops the two columns from `recipe`.
    `generation_run` gains `target_plugin_id` and `device_profile_id`, filled from each
    run's snapshot, so runs whose recipe was deleted keep their device too.
  - API: a recipe has `targets`, a list of `plugin/profile` values in order (at least one,
    at most 10, each once); `POST /api/recipes/{id}/generations` answers 202 with a list
    of runs, and `?target=plugin/profile` starts that target's run alone. A run has
    `targetPluginId`, `deviceProfileId` and `target`. The preview has `targets`, each with
    its contact cap, in place of the contacts section's single cap.
  - Generate refuses, before any run starts, when a target to run is not loaded, naming
    it; a target that fails while writing fails only its own run.
  - The recipe form lists the targets with move up, move down and remove buttons and an
    Add list; they post the form to `/recipes/targets` (or `/recipes/{id}/targets`), which
    gives it back changed without saving. The recipe page lists the targets, each with its
    contact cap and a button to generate it alone, beside Generate all. Several runs stay
    on the recipe page; one opens its own page. The run lists show each run's device and
    reload themselves while a run is unfinished.
  - ZIP names carry the device profile as well as the target, so two radios' files differ.
