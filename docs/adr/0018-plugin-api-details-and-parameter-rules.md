# ADR-0018: Plugin API details and the rules for parameter values (step 1a)

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context

Step 1a builds `plugin-api` from `PLAN.md` §5.5, ADR-0011 and ADR-0014. Some things were
left open:

- how parameter values, stored as text in a recipe's JSON spec, are read;
- what happens with blank, unknown or defaulted values;
- how the JSON from `/api/plugins` says which type a parameter has, given that `plugin-api`
  has no Jackson;
- what a target receives besides the IR;
- where shared value types (tones, positions, ids) live.

## Decision

- **Parameter values are text** (a string map), as recipe specs store them. The `plugin`
  feature's `ParameterParser` reads them against the specs into a typed `ParameterValues`:
    - values are trimmed, and a blank value counts as not given;
    - a value not given takes the spec's default, else it is an error if required;
    - yes/no values are `true`, `false` or `on` (a checked HTML box); not given is false;
      a yes/no parameter cannot be required;
    - multiple choices are comma-separated, so option values cannot contain commas;
    - integers and decimals are plain digits (no exponent, no thousands separator);
    - positions are `latitude,longitude`; distances are kilometres, above 0, up to the maximum;
    - uploads arrive as the run's file, never as a value;
    - keys that are not parameters of the plugin are errors, which catches typos in recipes;
    - every problem is reported at once, in spec order, then unknown keys.
- **Startup checks** in the plugin registry: every default must pass its own rules, and a
  plugin's declared kind must match the one plugin interface it implements.
- **`ParameterType.kind`** (`text`, `integer`, `geoPoint`, ...) names each type in JSON. The
  API then shows the type without Jackson annotations in `plugin-api`.
- **The IR checks itself:** constructing a `CodeplugIR` fails if ids repeat within a kind or
  a reference points at nothing. Candidates, source batches and channels check their own
  values (frequencies, color codes, DMR ids, country codes).
- **Targets** get a `TargetContext` (parameters, the chosen device profile, the report
  sink). `WriteReport` holds only file names and counts; report entries go through the
  sink as they happen. This narrows ADR-0014's `WriteReport`.
- **Shared value types live in `plugin-api`:**
    - `Tone` reads and writes the text codes of ADR-0012;
    - `GeoPoint` measures great-circle distance, for selection radius and merging;
    - `StableIds` builds the ids of ADR-0014;
    - `Power` has qdmr's five levels.
- **Packages** under `io.brulejr.pluginapi`: `parameter`, `radio`, `candidate`, `ir`,
  `source`, `transform`, `target`, `report`.

## Consequences

- A recipe with a mistyped parameter key or a bad value is rejected with every error at
  once, the same way on save and before a generation.
- A plugin with an inconsistent descriptor cannot reach a running instance.
- A faulty transform fails where it went wrong, not inside a radio's CPS.
- Forms can be rendered generically from `/api/plugins/{id}`.

## Alternatives considered

- **JSON-typed values** (numbers, arrays) in recipe specs: less parsing, but form posts
  and stored specs would need two forms, and HTML forms send text anyway.
- **Ignore unknown keys:** lets old recipes keep stale parameters silently.
- **Jackson annotations in `plugin-api`:** would break its standard-library-only rule.
