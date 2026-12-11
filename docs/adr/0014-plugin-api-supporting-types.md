# ADR-0014: Plugin API supporting types, stable ids and plugin libraries

- Status: accepted (2026-12-10)
- Date: 2026-12-10

## Context
`PLAN.md` §5.5 named several types without defining them: the HTTP client in
`SourceContext`, `ArtifactSink`, `WriteReport`, `Provenance` and `TransformContext`. It
required stable IR ids without a scheme. `plugin-api` may use only the Kotlin standard
library, and it was unclear what plugins themselves may depend on.

## Decision
- **HTTP:** `plugin-api` defines a small `SourceHttp` interface (GET with headers,
  response status, headers and a streamed body). The app implements it on
  `java.net.http.HttpClient` and applies the rules of §7 there: User-Agent, back-off on
  429, `Retry-After`, no retry on auth errors, stop on redirect for authenticated
  calls. Plugins cannot bypass them, and tests pass a fake.
- **Reports:** `ReportEntry` (severity, stage, code, subject, detail) and `Severity`
  live in `plugin-api`. Transforms and targets add entries through a `ReportSink` in
  their context. `WriteReport` is the target's entries plus file and record counts.
- **`ArtifactSink`:** `fun file(name: String): OutputStream`. The target writes its
  files; the `generation` feature zips them with `report.json` and `report.html`.
- **`Provenance`** on an IR channel: `candidateId`, plus the pool record's source ids
  for the report.
- **`TransformContext`:** the device profile, the report sink, and
  `candidate(id)` (ADR-0011).
- **Stable ids**, built from data that does not change between runs:
  - channels: `ch-<repeaterId>-<talkgroupNumber>-<timeslot>` (pool ids survive
    re-imports because of the provenance upsert), `ch-<repeaterId>-fm` for analog,
    `sx-<simplexId>` for simplex;
  - talkgroups: `tg-<network>-<number>`;
  - zones: `zone-<slug of name>`;
  - RX group lists: `rgl-<short hash of their sorted talkgroup ids>`.
- **Plugin libraries** are allowed, declared in the version catalog. `plugin-api` stays
  standard-library only. `target-qdmr` writes YAML with a small hand-written writer in a
  fixed order, so golden files do not change with a YAML library's formatting.

## Consequences
- The §7 rules are enforced in one place.
- Every stage reports the same way, and the report needs no translation step.
- The same input gives the same ids, so a small data change gives a small codeplug diff.
- The hand-written YAML writer must quote and escape correctly; golden tests cover it.

## Alternatives considered
- **`java.net.http.HttpClient` handed to plugins directly:** plugins would each have to
  apply the §7 rules.
- **Random or sequential ids:** every generation would renumber everything.
- **A YAML library (Jackson YAML, SnakeYAML) in `target-qdmr`:** less code, but output
  formatting can change on a library upgrade and break goldens.

## Amendments
- 2026-12-11: targets also get a `TargetContext` (parameters, device profile, report sink),
  and `WriteReport` holds only file names and counts; entries go through the sink
  (ADR-0018).
