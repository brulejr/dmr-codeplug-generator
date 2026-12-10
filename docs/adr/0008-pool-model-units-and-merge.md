# ADR-0008: Pool model: integer units, provenance per source, rule-based merge

- Status: proposed
- Date: 2026-12-07

## Context
The pool merges records from many sources and must stay explainable. Floating-point
MHz loses precision and breaks equality on frequency, which merging depends on.

## Decision
- Units as in `PLAN.md` §4.1: frequencies in `Long` hertz, CTCSS in tenths of a hertz,
  DCS as code plus inversion, times as UTC `Instant`.
- Tables as in §6.1. Each source's own normalized values live in
  `repeater_provenance.fields` (JSONB); the merged `repeater` row holds the chosen
  values.
- Merge rules as in §6.2: same owner scope, same RX and TX frequency, and same callsign
  or within 2 km. Field precedence by source `priority`, then recency. Missing records
  are retired after 3 consecutive missed runs, not deleted.
- Private records never merge into shared ones; they overlay them at selection time.

## Consequences
- Re-ingests update in place; merges can be explained and recomputed from provenance.
- Frequency-exact matching may miss a source that rounds frequencies; normalization in
  the source plugin must round to the channel step.

## Alternatives considered
- **Last-writer-wins without provenance:** simpler, but unexplainable merges.
- **Fuzzy frequency matching:** catches rounding, but risks merging distinct repeaters.

## Amendments
- 2026-12-10: ADR-0012 adds talkgroup ownership, per-source talkgroup plans, the
  radio's point of view for frequencies, text tone columns, simplex provenance, upload
  runs as complete snapshots, and source deletion. It drops the `visibility` columns.
