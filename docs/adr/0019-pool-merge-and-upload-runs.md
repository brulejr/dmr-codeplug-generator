# ADR-0019: How the pool merges source records, and how upload runs work (step 1b)

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context

Step 1b builds the pool (`catalog`), source runs (`ingest`) and the CSV import plugin
from `PLAN.md` §6, ADR-0008 and ADR-0012. These leave open:

- how the merge reaches the database, given JSONB provenance and set-based updates;
- whether an upload runs in the request or in the background;
- what "retired" means when several sources report one repeater;
- which way `source.priority` points;
- when simplex channels from different sources are the same channel;
- what protects the pool from a wrong file, given that an upload is a complete snapshot;
- who may create shared sources, and how API tools post without a CSRF token.

## Decision

- **Plain SQL with `JdbcClient`** for `catalog` and `ingest`, not Spring Data
  repositories. Tones are written and read as their text codes in that SQL; ADR-0012's
  Spring Data converter is not needed. `account` keeps its repository.
- **Upload runs are synchronous.** The file is stored under
  `<dmr.ingest.upload-dir>/<source>/<run>/`, the plugin reads it, and the merge runs in
  one transaction; a 5 MB CSV takes well under a second. Runs are recorded `RUNNING`
  first; runs still `RUNNING` at startup are marked failed. A failed run leaves the pool
  untouched. Background runs arrive with scheduled feeds (M3).
- **Retirement is per source record.** `repeater_provenance` and
  `simplex_channel_provenance` get `retired_at` and `missed_runs`. A merged row is
  re-merged from its active records and is retired only when none is left; a record that
  comes back is active again. A retired record's talkgroup plan is deleted.
- **Higher `priority` wins**, from -100 to 100, default 0; ties go to the most recently
  seen record.
- **Callsigns are optional.** Many existing codeplugs name channels without callsigns;
  a repeater may arrive without one, and the user adds it in the pool (step 1e).
  Without a callsign, a CSV row's default key is its name and frequencies.
- **Matching:** repeaters as in §6.2, with callsigns stored upper case; records without
  a callsign match by position only. Records the
  source already has are placed before new ones, and a repeater that this run has already
  matched is not matched again, so one file never merges two of its own rows.
  **Simplex channels** match on owner scope, frequency, mode and name (ignoring case).
- **Conflicts** are compared on callsign, name, mode, color code, tones, city, region,
  country and network; positions are left out, since they always differ a little. They are
  run warnings and are shown on the repeater's page.
- **Merges are serialized** with a PostgreSQL advisory lock for the transaction.
- **A CSV with no data rows fails**, so an empty or wrong file cannot retire a whole
  source. A bad row is skipped only after every check, so it never takes a key from a
  later good row.
- **Sources created in the UI or API are private** to their creator; shared sources come
  with the scheduled feeds (M3). Admins may delete shared sources.
- **Talkgroups are not removed with a source** in M1. Talkgroup sources (M3) give
  talkgroups their own records and clean-up.
- **HTTP Basic API calls skip CSRF** in `local-login` mode only: a request to `/api/**`
  that carries an `Authorization` header. The API answers 401 without a Basic challenge,
  so browsers never send that header on their own.

## Consequences

- The merge is readable top to bottom in `CatalogService.merge`, with its SQL in one
  repository, and it is tested against PostgreSQL.
- An upload's result is on screen when the request returns; very large files would hold
  a request thread, which the 5 MB limit bounds.
- Each source's view of a repeater survives any other source's changes, so removing or
  lowering a source restores the others' values.

## Alternatives considered

- **Spring Data JDBC aggregates for the pool:** awkward for JSONB maps, upserts on
  partial indexes and set-based retirement.
- **Background upload runs with progress over SSE:** more moving parts than M1 needs;
  the generation pipeline (step 1g) brings that machinery.
- **Retire the merged row when any source stops reporting it:** one stale source would
  hide a repeater that others still report.
