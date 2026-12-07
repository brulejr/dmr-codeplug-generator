# ADR-0002: Every source declares a storage policy

- Status: accepted (2026-12-07)
- Date: 2026-12-06

## Context

The DMR contacts list is too large and changes too often to store. RepeaterBook's terms
forbid keeping an offline copy or mirror. Other sources (BrandMeister talkgroups,
user imports) are fine to store and benefit from it.

## Decision

`SourcePlugin.storagePolicy` is one of `PERSIST`, `CACHE_TTL` or `STREAM_ONLY`. The
`ingest` and `generation` features enforce it: only `PERSIST` sources write to pool
tables; `CACHE_TTL` sources go through a bounded, expiring cache keyed by query;
`STREAM_ONLY` sources are consumed once inside a generation.

## Consequences

- "Never store contacts" and "respect RepeaterBook's terms" become one mechanism,
  checked in one place.
- Generations that use `CACHE_TTL` or `STREAM_ONLY` sources depend on those services
  being up; the report must say when a live source failed.

## Alternatives considered

- Special-casing contacts only: leaves RepeaterBook and future restricted sources
  without a rule.

## Amendments

- 2026-12-07: a `STREAM_ONLY` source may keep its raw download as a short-lived file
  outside the database so that several generations share one fetch (ADR-0003). It is
  still never parsed into pool tables.
