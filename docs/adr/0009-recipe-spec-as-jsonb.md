# ADR-0009: A recipe's selection and transform chain are one JSONB document

- Status: proposed
- Date: 2026-12-07

## Context
A recipe holds a selection (sources, area, networks, modes) and an ordered chain of
transforms, each with parameters defined by its plugin's descriptor. Parameter shapes
vary by plugin and change as plugins evolve.

## Decision
`recipe.spec` is a JSONB document with a `spec_version` column:
`{selection: {...}, transforms: [{pluginId, params: {key: value}}...]}`. The `recipe`
service validates it against the plugin descriptors on save and before each generation.
A generation stores a snapshot of the spec. Migrations of old specs happen in code,
keyed by `spec_version`.

## Consequences
- New plugins and parameters need no schema migration.
- No referential integrity from spec to plugins; validation reports unknown or disabled
  plugins as recipe errors.

## Alternatives considered
- **Normalized tables** (`recipe_transform`, `recipe_transform_param`): integrity, but a
  migration per parameter shape and awkward ordering updates.

## Amendments
- 2026-12-10: the spec gains an `expansion` section between `selection` and
  `transforms` (ADR-0011): `{selection: {...}, expansion: {...}, transforms: [...]}`.
  Area and network filters belong to `selection`, not to the transform chain.
