# ADR-0010: Generations run asynchronously, report progress over SSE, and produce a ZIP

- Status: proposed
- Date: 2026-12-07

## Context
A generation can take a while (contacts streaming, live sources), and users should see
progress. The output is several files plus a report, kept for a limited time.

## Decision
As in `PLAN.md` §5.7: a bounded virtual-thread executor; a `GenerationRun` row with a
recipe snapshot; in-memory progress events exposed as SSE, with persisted status as the
fallback; a ZIP per run on the `artifacts` volume containing the target files,
`report.json` and `report.html`; a daily purge after `dmr.generation.retention`
(default 7 days).

## Consequences
- Requests don't block; the htmx page follows progress live.
- In-flight progress is lost on restart; such runs are marked `FAILED` at startup.

## Alternatives considered
- **Synchronous generation in the request:** simplest, but no progress and request
  timeouts behind Traefik.
- **A job queue (e.g. a Postgres-backed queue):** durable, but more than one instance
  and a handful of users need.
