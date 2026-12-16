# ADR-0046: A finished generation's codeplug on its page

- Status: accepted (2026-12-15)
- Date: 2026-12-15

## Context

The Codeplug card shows what a recipe would generate now, built from the pool as it is
(ADR-0032, ADR-0044), and the editor changes it (ADR-0045). What a generation actually
wrote is only in its ZIP: the radio's files and `report.json`. To see a run's channels and
zones, the owner has to unzip it and read files in a CPS's format, and by then the recipe
page shows today's pool, not what was written. The owner wants a run's codeplug on the
run's page, in the Codeplug card's tables (owner, 2026-12-15).

The run can't be built again to show it: the pool, the recipe and its edits all change
after it runs. What it wrote has to be kept when it is written.

## Decision

1. **Keep what was written.** After the fit, a generation also asks its target to
   `prepare` the codeplug (as the radio view does, ADR-0044, with the run's own target
   settings and its report entries left out), and keeps the result as `codeplug.json` beside
   `report.json` in the run's directory. It has the preview's tables: channels as
   `PreviewChannel` (flat, references named), zones, scan lists, RX group lists and talkgroups,
   with `"v": 1`. Not the IR itself: its channels are a sealed hierarchy, and the tables are
   what is shown. The radio settings and the streamed contacts are not kept; the report
   already counts the contacts.
2. **Not in the ZIP.** The ZIP holds what goes to the radio and its report. The file is the
   page's, like the report kept beside the ZIP.
3. **Lifetime.** It goes with the run: deleted with the run (ADR-0028) and by the
   retention purge. A run without it (one from before this, failed or expired) says so on its
   page; the API answers 404.
4. **API.** `GET /api/generations/{id}/codeplug`, the viewer's own runs only, in the preview's
   shape: `counts`, `channels`, `zones`, `scanLists`, `rxGroupLists`, `talkgroups` and the
   run's report `entries`. A Bruno request.
5. **Page.** The run's page gets a Codeplug card under its report, with the recipe page
   card's tables (zones with their channels, talkgroups, RX group lists, scan lists), folded,
   and the same channel row budget. The tables become one template both cards use, so they
   stay alike.

## Consequences

- A run's page shows what went to the radio, as it was, whatever the pool and recipe became.
- Each run keeps one more file, about the size of its report; a large codeplug of 4,000
  channels is around a megabyte of JSON.
- Runs from before this change show no codeplug; generating again gives one.

## Alternatives considered

- **Build the run again from its recipe:** shows today's pool, not what was written.
- **Parse the radio's files back:** one reader per target and format, for files the app
  just wrote; the import plugins read some of them, but not every target has one.
- **Keep it in the database:** a JSONB column per run, but artifacts and reports already
  live on the artifacts volume with their purge; a file keeps them together.
- **Store the IR:** needs polymorphic JSON for the sealed channel types, and would still be
  turned into the tables to show it.

## Amendment for step 11a (proposed)

As built:

- **The target prepares the codeplug twice:** once inside `write`, and once more for
  `codeplug.json`, with the run's own settings and files and a report sink that drops what it
  says (the first call's entries are already in the report). Preparing is naming and
  re-ordering, cheap next to writing. Asking every target to hand back what it wrote would
  change the plugin API for this alone.
- **`RunCodeplug`** is the file's document: `v`, then the preview's tables. The API builds a
  `CodeplugPreview` from it, with `view` set to the run's `plugin/profile`, the run's
  repeater and simplex counts, the tables' counts, and the warnings, errors and entries of
  the run's `report.json`. It has no `contacts`.
- **Deleting and the purge** already remove the run's whole directory, so the file goes with
  them without code of its own; the tests check it.

## Amendment for step 11b (proposed)

As built:

- **The card is in the run's panel**, under its report, for a successful run only: a failed
  run wrote nothing and an expired one has lost it. It is a folding card (`run-codeplug`), shut
  at first, and its body loads the first time it opens (`GET /generations/{id}/codeplug`,
  `hx-trigger="intersect once"`), as the editor's Zones do (ADR-0045, 10c2): a large
  codeplug is a lot of rows, and the panel is re-rendered while the run works.
- **One template for the tables**, `codeplugTables`: zones with their channels within the
  row budget, talkgroups, RX group lists, scan lists and, on the recipe's card only, the
  report. The run's page has its report already, so its card leaves it out. A zone past the
  budget names the run's own API path for the rest.
- **A run that kept none** (from before 11a) gets a note in the card to generate again.
- **The report folds below it** (the owner's review of 11b): the run's Report card is a
  folding card too (`run-report`), shut at first, under the Codeplug card, with its entry
  count in its header.
- **Counts once** (the owner's review of 11b): the Codeplug card shows no counts of its own;
  the Run card above it has the run's. The API keeps its `counts`.

