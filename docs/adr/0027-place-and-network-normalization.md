# ADR-0027: Normalized countries, regions and networks

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context

Sources spell places and networks differently. The owner's CPEditor import gives
regions like `VT`; RadioID gives `Vermont` and `United States`; the CSV format asks for
`US`. Recipes match regions as literal text (ADR-0013, ADR-0024), so `VT` does not find
RadioID's `Vermont`, and contact filters must use RadioID's spelling (ADR-0025). Networks
vary too: RadioID's repeater list has `BM`, `Brandmeister` and `BrandMeister` for one
network, and talkgroups are matched across sources by network and number (§6.2), so an
unnormalized network splits one talkgroup into several. PLAN.md §4.1 already says
countries are ISO 3166-1 alpha-2 and regions ISO 3166-2 "where known"; ADR-0013 left it
for M3, when the feeds arrive.

## Decision

1. **One normalizer in `plugin-api`** (`pluginapi.place`, standard library and JDK only),
   so the core and plugins (such as the contact filter) agree:
    - **Country** → ISO 3166-1 alpha-2 from the code (`US`, `USA`) or its English name
      (`United States`, plus common forms such as `USA`, `United States of America`),
      using the JDK's ISO country list. Unknown text is kept as given, trimmed.
    - **Region** → ISO 3166-2 for the **United States** (50 states, DC, territories) and
      **Canada** (provinces and territories), from the postal code (`VT`), the full name
      (`Vermont`) or the ISO code (`US-VT`), ignoring case. The country, when known, settles
      which list; with none, US then Canada is tried. Other regions are kept as given.
    - **Network** → a fixed alias list: `BM`, `Brandmeister`, `BrandMeister` →
      `BrandMeister`; `DMR-plus`, `DMRplus`, `DMR+` → `DMR+`; `TGIF`; `DMR-MARC`; `None`
      and blank → none. Others are kept as given, trimmed.
2. **Applied at ingest.** The core normalizes every repeater, simplex channel and
   talkgroup a source returns before merging; each source's provenance keeps the
   normalized values. Pool edits are normalized when saved.
3. **Shown short.** The pool stores `US-VT`; pages show `VT` (the part after the dash)
   and the country code; the full name is the tooltip.
4. **Filters accept any spelling.** A recipe's country and regions, and its contact
   countries and regions, are normalized when saved, so `VT`, `Vermont` and `US-VT` select
   the same repeaters. The RadioID contact plugin normalizes each row's country and state
   before comparing.
5. **Existing data** is normalized once by a Flyway Java migration over source
   provenance, merged rows, pool edits and recipe specs.

## Consequences

- Recipes and feeds agree without the owner retyping regions.
- Places outside the US and Canada still match only as written; more lists can be added
  to the normalizer later without touching sources.
- A network spelled in an unexpected way stays separate until it joins the alias list.

## Alternatives considered

- **Normalize at selection only:** stored data stays mixed, every query pays, and
  talkgroup matching (by network) stays broken.
- **A geodata library or service:** heavier than two fixed lists for the places in use;
  `plugin-api` must stay dependency-free.
- **Full names as the stored form:** longer, and not what §4.1 promises.

## Amendments

- 2026-12-11, step 3a:
  - The normalizer is `pluginapi.place.Places`; the core applies it to each batch before
    merging (`BatchNormalizer`). A talkgroup's network that normalizes to none keeps its
    own text, since a talkgroup always has a network.
  - A recipe's country, and each contact country, must normalize to an ISO code; other
    text is refused with a message. Contact regions take the single contact country when
    there is one, else US then Canada.
  - An edited region takes the country edited with it, else the repeater's.
  - The migration is `V7__Normalize_places` (Kotlin). Where two talkgroups become one,
    the one already spelled right is kept and takes the other's name (if it has none) and
    plans.
  - The RadioID contact plugin compares normalized places but writes RadioID's own
    spelling (`Vermont`) to the call-sign database, so the radio shows full names.

