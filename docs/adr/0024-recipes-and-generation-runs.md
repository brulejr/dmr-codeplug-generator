# ADR-0024: Minimal recipes and generation runs

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context

Step 1g makes the first codeplug end to end: a minimal recipe, selection from the pool,
expansion by ADR-0013, the qdmr target (ADR-0023), and an asynchronous run that leaves a
ZIP and a report (§5.7, ADR-0010). ADR-0009 and ADR-0011 fix the shape of the recipe spec
and the pipeline, but not what M1's selection offers, how a run is shown while it works, or
how channels are named before `transform-core` exists.

## Decision

1. **Two features.** `recipe` owns recipes, their spec and validation; `generation` owns runs,
   expansion, packaging and progress. Selection is a catalog query
   (`CatalogService.candidates`), so every pool read stays in the catalog and goes through
   the user's edit layer (ADR-0022).
2. **Recipe spec, version 1:** `{selection, expansion, transforms}`. M1's `selection` has
   `sourceIds` (empty means every source), `includeManual` (records added by hand),
   `country`, `regions` and `includeSimplex`. `expansion` is empty until M4. `transforms`
   is empty until `transform-core`; a run applies any listed transform in order. The
   target and device profile are columns, chosen together in the form as
   `target-qdmr/qdmr-generic`. Names are unique per user, ignoring case; a user may keep
   `dmr.recipe.max-recipes` recipes (default 100).
3. **Selection rules.** Retired and hidden records are never selected. Country and regions
   match trimmed text, ignoring case (ADR-0013), and apply to repeaters only: simplex rows
   have no place. A DMR repeater or DMR simplex row without a color code is left out with a
   `MISSING_COLOR_CODE` warning (stage `select`); a mixed one keeps its FM channel. The plan
   in use is the user's own plan, or that of the highest-priority source.
4. **Channel names until `transform-core`:** a DMR channel is `<repeater name> <talkgroup
name>`, with `TG <number>` when the talkgroup has no name; a mixed repeater's FM channel
   is `<name> FM`; FM repeaters and simplex rows keep their names. Names are not shortened:
   the generic qdmr profile has no limits, and fitting comes in M4.
5. **Radio settings** come from the user's profile: callsign as the first intro line,
   callsign and DMR ID as the radio id. A run refuses to start without both (HTTP 409 in
   the API, a message with a link to the profile on the page).
6. **Runs.** A run is inserted as `QUEUED` with a snapshot of the recipe, then executes on
   a virtual-thread executor; a semaphore of `dmr.generation.max-concurrent` (default 2)
   bounds how many work at once. Runs keep the recipe's name and survive its deletion.
   Runs left `QUEUED` or `RUNNING` at startup are marked failed. Contacts are not passed
   to the target until M2.
7. **Progress.** In-memory per-run progress, streamed over SSE to the run's page with
   htmx 4's `hx-sse` (§5.7): each message is the progress bar as HTML; the last makes the
   page load its result panel, then a `done` event closes the stream. A page that connects
   after the run finished gets that last message at once. The page also re-reads the panel
   every 10 seconds while the run is unfinished, in case a message is missed.
8. **Artifacts.** `<artifact-dir>/<run-id>/<recipe-slug>-<target>-<yyyyMMdd-HHmm>.zip`
   (UTC), holding the target's files, `report.json` and `report.html`. `report.json` is
   also kept beside the ZIP so the page can show the report. Downloads come from
   `/api/generations/{id}/artifact`, for the run's owner only. A daily job at 03:30 removes
   artifacts older than `dmr.generation.retention` (default 7 days) and marks their runs
   `EXPIRED`.

## Consequences

- The whole pipeline runs today with one target and no transforms; later steps add
  transforms, the fit step and contacts without changing the run's shape.
- Progress is lost on restart, but the run is then marked failed and its page reads the
  stored status, so nothing hangs.
- Channel names can be long and repetitive until `transform-core` names them.
- Region matching is literal: `VT` does not match `Vermont` until regions are normalized
  in M3.

## Alternatives considered

- Polling instead of SSE: simpler, but §5.7 and ADR-0010 chose SSE; polling stays only as
  the slow fallback.
- Selection in the `generation` feature with its own SQL: duplicates the pool's edit
  overlay, which the catalog already owns.
- Refusing DMR records without a color code at import: the pool keeps them so they can be
  fixed by editing (ADR-0022); selection reports them instead.
