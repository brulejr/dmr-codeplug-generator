# ADR-0011: Selection builds candidates; a core expansion step builds the IR

- Status: accepted (2026-12-10)
- Date: 2026-12-10

## Context
`PLAN.md` §5.5 had every transform take and return the codeplug IR. But several planned
transforms need data the IR does not hold. The area and network filters, zones by city,
and naming templates such as `{city} {tg}` need location and network. Talkgroup
expansion turns repeaters into channels, so its input cannot be channels.

## Decision
Combine two of the options considered: filtering moves into the recipe's selection, and
a defined expansion step sits between selection and the IR.

1. **Selection filters.** The recipe's `selection` covers sources, country and region,
   radius from a point, networks and modes. It runs as queries on the pool. Area and
   network filters are not transform plugins.
2. **Selection produces a `CandidateSet`** (in `plugin-api`). It holds
   `CandidateRepeater` records (pool id, callsign, name, frequencies, mode, color code,
   tones, location, city, region, country, network, talkgroup plan as talkgroup +
   timeslot entries), `CandidateSimplex` records, and the talkgroups they reference.
   Private records overlaying shared ones (ADR-0008) and live `CACHE_TTL` sources are
   resolved before this point.
3. **Expansion is a core step** in the `generation` feature, not a plugin. It turns
   candidates into IR channels, talkgroups and RX group lists using options from the
   recipe spec's new `expansion` section. ADR-0013 gives the M1 rules.
4. **Channels remember their candidate.** Each IR channel's `provenance` carries a
   `candidateId`. `TransformContext.candidate(id)` returns that candidate, so transforms
   can read city, network or location without the IR carrying them.
5. **Transforms run after expansion, IR to IR.** `transform-core` provides naming,
   zone building, scan list building and ordering.

The recipe spec (ADR-0009) becomes `{selection, expansion, transforms}`.

## Consequences
- The IR stays a small, vendor-neutral model of the output.
- All filtering happens in one place, as SQL. The recipe editor's preview counts (§9)
  come from the same queries.
- A new kind of filter means a change to the core selection, not a new plugin. Filter
  kinds are few and stable, so this is acceptable.
- Other ways of building channels (for example a user-defined talkgroup list) are
  expansion options in the recipe, not plugins.

## Alternatives considered
- **Selection only (option a):** solves the filters, but leaves talkgroup expansion
  with no input type and transforms with no metadata.
- **Candidate layer only (option b):** filters as candidate-to-candidate plugins add a
  second transform kind for little gain over SQL.
- **Attributes map on IR channels (option c):** untyped metadata copied into every
  channel, and a target could start depending on it.
