# ADR-0012: Pool refinements: talkgroup ownership, tones, upload snapshots, source deletion

- Status: accepted (2026-12-10)
- Date: 2026-12-10

## Context
Reviewing `PLAN.md` §6 before step 1b found gaps in ADR-0008's pool model:
- A private CSV import could write into the shared `talkgroup` table.
- `talkgroup_assignment` had no key, so a re-import could not replace a plan.
- Frequency direction, tone storage and simplex provenance were unstated.
- Ownership was stored twice (`owner_id` and `visibility`).
- The rule to retire records after missed runs did not fit CSV uploads.
- Deleting a source was not covered.

## Decision
- **Frequencies are from the radio's point of view** everywhere: `rx_hz` is what the
  radio receives (the repeater's output), `tx_hz` what it transmits. Source plugins
  convert from "output + offset".
- **Talkgroups have an owner scope.** `talkgroup.owner_id` is null for shared rows.
  Uniqueness is per owner scope, network and number (two partial unique indexes). A
  private talkgroup replaces the shared one with the same network and number at
  selection, like repeaters. `name` is nullable; generation falls back to `TG <number>`.
- **Talkgroup plans belong to a source.** `talkgroup_assignment` is keyed on
  repeater, talkgroup, timeslot and source, and records `last_run_id`. A run replaces
  that source's whole plan for each repeater it touches. At selection, a repeater's
  plan comes from the highest-priority source that has one. Plans from different
  sources are never merged.
- **Tones are one text column each:** `C1000` (CTCSS 100.0 Hz), `D023N` or `D023I`
  (DCS normal or inverted). A check constraint rejects other values, and a Spring Data
  JDBC converter maps the column to and from `Tone`. Repeaters and simplex channels
  both have `rx_tone` and `tx_tone`.
- **Simplex provenance** lives in `simplex_channel_provenance`, shaped like
  `repeater_provenance`.
- **`owner_id` alone sets visibility.** The `visibility` columns on `source` and
  `recipe` are dropped. Null owner means shared; sharing with named users goes through
  the share tables (M6).
- **An upload is a complete snapshot.** A user creates named CSV sources; each upload
  is a new run of one. Records missing from the new file are retired at once. The rule
  of retiring after `dmr.catalog.retire-after-runs` missed runs applies to scheduled
  and manual feed runs only, where it guards against a briefly broken feed.
- **Deleting a source** deletes its provenance, talkgroup assignments, runs and stored
  uploads. Merged rows are recomputed from the provenance left; rows with none left are
  deleted. Only admins delete shared sources, and the UI offers disabling first.

## Consequences
- Private imports cannot change shared data, including talkgroups.
- A repeater's talkgroup plan is always one source's real plan.
- Re-uploading an edited file behaves the way a user expects: removed rows go.
- Tones stay readable in SQL and the CSV format, at the cost of a custom converter.

## Alternatives considered
- **Typed tone columns** (CTCSS tenths, DCS code, inverted flag, per direction): six
  columns per row and a constraint that at most one tone kind is set.
- **Union of talkgroup plans across sources:** produces plans no repeater has.
- **Keep the missed-runs rule for uploads:** a row removed from a file would linger
  for three more uploads.

## Amendments
- 2026-12-11: the pool is written with plain SQL (`JdbcClient`), so tones are mapped to
  their text codes there instead of by a Spring Data converter; retirement is tracked per
  source record (ADR-0019).
