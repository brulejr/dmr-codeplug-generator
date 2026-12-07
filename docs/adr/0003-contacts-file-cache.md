# ADR-0003: The RadioID contacts download may be cached as a file for a few hours

- Status: accepted
- Date: 2026-12-07

## Context
The RadioID user database is large (hundreds of thousands of rows) and changes daily.
The plan says contacts are never stored (ADR-0002, `STREAM_ONLY`). Downloading it again
for every generation is slow and unkind to RadioID when several generations run close
together, for example the same recipe for two device profiles.

## Decision
The `contacts` feature keeps the raw RadioID download as one file on the
`contacts-cache` volume, shared by all users, for `dmr.contacts.cache-ttl` (default
`6h`). Generations stream and filter that file; it is never parsed into Postgres. When
the file is older than the TTL, the next generation downloads it again (one download at
a time; others wait for it). If a download fails and a stale file exists, the
generation uses it and records a `WARN` in its report.

## Consequences
- One download serves many generations; generation time drops.
- "Never stored" now means "never in the database, never longer than a few hours".
- The cache volume needs room for the file (tens of MB).

## Alternatives considered
- **No cache, re-download per generation:** strictest reading, but slow and wasteful.
- **Cache in Postgres:** contradicts the never-stored rule and the reason for it.
