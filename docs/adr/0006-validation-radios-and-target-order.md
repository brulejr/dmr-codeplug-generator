# ADR-0006: Validate against the owner's radios; target order follows them

- Status: accepted
- Date: 2026-12-07

## Context
Golden files are only trustworthy once imported into a real CPS and written to a real
radio. The owner has a Baofeng DM-32UV, a Radioddity GD-168 and a Radioddity DB25-D.
qdmr supports the DM-32UV since 0.14 (latest 0.15.1, checked 2026-12-07); it does not
list the GD-168 or the DB25-D, by name or as an alias.

## Decision
1. qdmr YAML first; the DM-32UV is validated through it.
2. Then native targets for the GD-168 and the DB25-D, starting with a research step
   that finds each radio's CPS and whether it imports CSV or another text format.
3. AnyTone and OpenGD77 CSV targets move to the backlog: there is no owned radio to
   validate them against.

## Consequences
- M5 starts with research, and may conclude that a radio has no usable import format.
- If qdmr later supports either radio, its native target may become unnecessary.

## Alternatives considered
- **Keep AnyTone and OpenGD77 next:** wide user base, but goldens could not be validated.
