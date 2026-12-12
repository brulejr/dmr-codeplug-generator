# ADR-0029: Fitting a codeplug to its radio, and the first transforms

- Status: accepted (2026-12-12)
- Date: 2026-12-12
- Deciders: owner, Claude

## Context

M4 delivers the transform plugins, the full recipe editor and device profiles with a fit
step (PLAN.md §5.1, §12). Two findings from the M4 planning pass shape it:

- **A real recipe does not fit the DM-32UV today.** With the RadioID feed, a United
  States recipe selects about 5,000 repeaters, which expand to 12,697 channels in a
  single zone. qdmr 0.15.1 (`dm32uv_codeplug.hh`) gives the DM-32UV at most 4,000
  channels; 250 zones of 64 channels; 31 scan lists of 15 channels; 32 RX group lists of
  32 talkgroups; 800 talkgroups; names of 16 characters for channels, zones and
  talkgroups and 11 for scan lists and RX group lists. The device profile written in 2b
  declares only the channel, talkgroup and contact limits. qdmr refuses a codeplug past
  these limits, so today it would refuse the file.
- **RadioID's repeaters have no coordinates.** A radius selection or "keep the nearest"
  rule has nothing to work with for feed data, so fitting cannot rank by distance.
  Places (country, region, city) and network are reliable after ADR-0027.

The risk table (§13) asks that device limits never corrupt a codeplug silently: every
change the fit makes must be in the report.

## Decision

1. **Fit to device is a core step**, not a plugin, run per target after the transform
   chain and before the writer (§5.1). It reads the target's device profile and changes
   only what the profile forces, in this order, each change a report entry at stage
   `fit`:
    1. **Features:** channels of a mode the radio lacks are dropped (`FIT_MODE`); on a
       radio without `DUAL_TIMESLOT`, TS2 channels are dropped (`FIT_TIMESLOT`).
    2. **Channels** past `maxChannels` are dropped, keeping the IR's order, which the
       transforms set (`FIT_CHANNELS`). References to them go from zones and scan lists.
    3. **Talkgroups** past `maxTalkgroups` are dropped, keeping those used by most
       channels, ties in IR order. A channel transmitting to a dropped talkgroup is
       dropped (`FIT_TALKGROUPS`); RX group lists lose it.
    4. **RX group lists** longer than `maxTalkgroupsPerRxGroupList` are cut, keeping
       their order (`FIT_RX_GROUP_LIST`). Lists past `maxRxGroupLists` are dropped and
       their channels keep no RX group list (`FIT_RX_GROUP_LISTS`).
    5. **Zones** longer than `maxChannelsPerZone` are split into `Name 1`, `Name 2`, ...
       in order (`FIT_ZONE_SPLIT`); zones past `maxZones` are dropped, their channels
       staying in the codeplug outside any zone (`FIT_ZONES`).
    6. **Scan lists** longer than `maxChannelsPerScanList` are split the same way and
       each channel points at its part (`FIT_SCAN_LIST_SPLIT`); lists past `maxScanLists`
       are dropped and their channels keep no scan list (`FIT_SCAN_LISTS`).
    7. **Names** longer than the profile allows are shortened: spaces and vowels after
       the first letter of each word go first, then the end is cut (`FIT_NAME`). Zone,
       scan list, RX group list and talkgroup names stay unique: a clash ends in `~2`,
       `~3`. Channel names may repeat, as radios allow.
       The fit never reorders, renames or regroups beyond this; shaping the codeplug is the
       transforms' work, and the fit's report says what a recipe should change.
2. **The report keeps every change.** `report.json` holds every entry; `report.html`
   and the run page show the first 200 entries of each code with the count of the rest,
   so a 9,000-channel cut stays readable.
3. **Device profiles carry the full limits.** The DM-32UV profile gets every limit above
   from qdmr 0.15.1. qdmr's own limit table lets a scan list hold 31 channels where its
   codeplug layout holds 15; the profile uses 15. The generic qdmr profile stays without
   limits.
4. **`transform-core`** is one plugin module holding the first transforms, each a
   `TransformPlugin` with declared parameters (ADR-0018), run in the recipe's order:
    - **Zones** (`transform-zones`): replaces the expansion's single zone with zones by
      `site` (one per repeater, named `{region} {city}`, as the owner's codeplugs do),
      `city`, `region`, `network`, `band` or `one`; simplex channels get a zone of their
      own. Default `site`.
    - **Names** (`transform-names`): channel names from a template over `{name}`, `{city}`,
      `{callsign}`, `{tg}` (talkgroup name, or `TG <number>`), `{tgnum}`, `{ts}`, `{band}`,
      `{mode}`, with an abbreviation list (`Wide=Wd, Local=Lcl`); default `{tg}`, since
      the zone names the site. Names are made to fit the device's length here, the fit's
      shortening being the safety net.
    - **Scan lists** (`transform-scan-lists`): one per zone, or none (default one per
      zone); each channel scans its zone's list.
    - **Order** (`transform-order`): sorts channels inside each zone by talkgroup number,
      timeslot or name, and zones by name or by the recipe's selection order; stable, so a
      small data change gives a small codeplug diff.
5. **Recipe editor:** a Transforms card lists the recipe's chain with add, move and
   remove, as the target list does (ADR-0028); each step shows its plugin's parameters
   as a form, checked as the plugin declares them. A new recipe starts with Zones,
   Names, Scan lists and Order at their defaults; existing recipes keep an empty chain
   until the owner adds steps, so their output does not change unasked.
6. **Expansion options** (ADR-0013's deferred defaults) become recipe settings: power
   (high or low) and analog bandwidth (wide or narrow), with the selection gaining
   network and mode filters. A radius filter waits for data with coordinates.

## Consequences

- Any recipe produces a codeplug the radio accepts; what it lost is in the report, so
  the owner narrows the selection or the transforms rather than learning it from qdmr.
- The same recipe gives each radio its own fitted output, the M4 exit criterion; a
  radio-specific need beyond the profile (per-target transform settings, ADR-0028) waits
  until a real case shows one.
- `spec_version` stays 1: transform steps and the new expansion and selection fields are
  optional, so stored specs read as before.

## Alternatives considered

- **Fit as a transform plugin** the owner adds: a recipe without it would still break the
  radio, which the fit exists to prevent. Rejected.
- **Refuse a recipe past the limits** and name what to change: safe, but a feed-sized
  pool then never generates without hand-tuning first. Rejected; the report shows the
  cuts instead.
- **Rank by distance from a home point** when cutting channels: the feed has no
  coordinates. Deferred until a source provides them (RepeaterBook, M7).

## Amendments

- 2026-12-12, step 4a (implementation):
  - **Name shortening refined.** The golden test showed that cutting the end of a long
    channel name removes its talkgroup, the part that tells channels apart, so every
    channel of a repeater ended with the same name. Shortening now runs: vowels after
    the first letter of each word, from the last word back; then every word but the last
    cut to three letters, from the first on, leaving words with digits whole; then
    spaces, from the right; then the end. The last word is kept longest.
  - The fit is `DeviceFitter` in the `generation` feature, run per target after the
    transform chain, with the progress step "Fitting to <radio>". Splits and renames are
    `INFO` entries; drops are `WARN`. Zones and RX group lists left with no channels or
    talkgroups are dropped too (`FIT_ZONES`, `FIT_RX_GROUP_LISTS`), as qdmr refuses an
    RX group list without talkgroups.
  - The goldens are `src/test/resources/golden/fit/`: one made-up recipe (a repeater with
    40 talkgroups on both timeslots, an FM repeater, a simplex channel) for the generic
    profile, unchanged, and for the DM-32UV: two zones, a 32-talkgroup RX group list and
    shorter names.
- 2026-12-12, step 4b (implementation):
  - `plugins/transform-core` holds the core transforms; the first is **Names**
    (`transform-names`), with three parameters: `template` for DMR repeater channels
    (default `{tg}`), `fmTemplate` for FM repeater channels (default `{name}`) and
    `abbreviations` (`word=short`, comma-separated, whole words, ignoring case; an empty
    short form drops the word). Placeholders: `{name}`, `{city}`, `{callsign}`, `{tg}`,
    `{tgnum}`, `{ts}`, `{band}`, `{mode}`; an unknown one is refused when the recipe is
    saved. Simplex channels keep their names, and a template that comes out empty (say,
    `{callsign}` for a repeater without one) keeps the channel's name. Names longer than
    the radio shows are shortened with the fit's rule, with a `NAME_SHORTENED` `INFO`
    entry, so the fit seldom has to rename them; names are not made unique, as channels
    in different zones may share one.
  - The name-shortening rule (`NameFit`) moved to `plugin-api` (`io.brulejr.pluginapi.naming`)
    so the fit and the transforms share it.
  - The Transforms card on the recipe page saves each change at once, apart from the
    recipe form: add (with the transform's defaults), move, remove, and each step's
    settings, checked against the plugin when saved. `PUT /api/recipes/{id}/transforms`
    replaces the whole chain; errors are keyed `transforms[i].pluginId` or
    `transforms[i].params.<key>`. A chain holds at most 20 steps.
- 2026-12-12, step 4c (implementation):
  - **Zones** (`transform-zones`), parameter `by`: `site` (default), `city`, `region`,
    `network`, `band` or `one`, and `simplexZone` (default `Simplex`). By `site`,
    repeaters in the same city share one zone, `VT Burke`, as the owner's codeplugs
    hold both Burke repeaters in one zone; a repeater without a city gets a zone named
    after it. `one` keeps the expansion's single zone (named after the recipe), simplex
    included. A DMR repeater without a network goes in `Other`, an FM one in `FM`.
    Zones come in the order of their first channel; Order (4d) sorts them.
  - **Scan lists** (`transform-scan-lists`), parameter `mode`: `perZone` (default) or
    `none`. A channel in several zones scans the first one's list.
  - New recipes start with the chain in `dmr.recipe.default-transforms`: Zones, Names,
    Scan lists, at their defaults; Order joins it in 4d. Transforms not loaded are left
    out. Existing recipes keep their chain.
- 2026-12-12, step 4d (implementation):
  - **Order** (`transform-order`): `channels` by `talkgroup` (number, then timeslot; the
    default), `timeslot`, `name` or `frequency`, FM channels after DMR ones; `zones` by
    `name` (default) or `keep`; `simplexLast` (default on) puts zones holding only
    simplex channels last. Scan lists follow the same rules, RX group lists go by name,
    and the codeplug's channel list follows the zones, so the fit cuts from the last
    zone. Every sort ends on stable ids: the same data gives the same file, whatever
    order the pool returns it in, and a change to one repeater changes only its zone.
    Order joins the default chain.
  - **Power** (`HIGH`, `MID`, `LOW`; default high) and **FM bandwidth** (`WIDE`,
    `NARROW`; default wide) are kept in `spec.expansion` and applied by the expansion to
    every channel.
  - **Selection** gains `networks` (normalized names; empty keeps all) and `modes`
    (`DMR` or `FM`; empty, or both, keeps both). Networks apply to DMR: an FM-only
    repeater has none and stays, and a mixed repeater on another network keeps only its
    FM side when FM is wanted. Modes narrow a mixed repeater to the mode wanted and
    apply to simplex channels too.
