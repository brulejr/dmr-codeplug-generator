# Sources and Targets

Research notes for the plugin backlog. Checked 2026-12-06; re-check each before
building its plugin. "Verify" marks items not yet confirmed against current docs.

## Sources (ingest plugins)

| Source                     | Kind                                                                | Data                                                 | Storage policy            | Notes                                                                                                   |
| -------------------------- | ------------------------------------------------------------------- | ---------------------------------------------------- | ------------------------- | ------------------------------------------------------------------------------------------------------- |
| RadioID.net user database  | Feed (bulk CSV/JSON)                                                | private contacts (DMR ID, callsign, name, location)  | `STREAM_ONLY`             | the contacts source: `https://radioid.net/static/user.csv` (17 MB) or `users.json` (86 MB), public, no key, refreshed daily about 05:00 UTC (checked 2026-12-11; ADR-0025) |
| RadioID.net repeaters      | Feed                                                                | DMR repeaters with color code, location              | `PERSIST`                 | `https://radioid.net/static/rptrs.json` (6 MB, daily, no key, no published terms; no coordinates); static BrandMeister plans per repeater (checked 2026-12-11; ADR-0026) |
| BrandMeister API           | Feed (REST)                                                         | talkgroups; repeater static TG assignments           | `PERSIST`                 | API v2, no key for reads: `/v2/talkgroup` (all names), `/v2/device/<id>/talkgroup` (checked 2026-12-11; ADR-0026) |
| TGIF network               | Feed                                                                | talkgroup list                                       | `PERSIST`                 | verify endpoint                                                                                         |
| RepeaterBook               | Feed (REST, `api/export.php` NA, `api/exportROW.php` rest of world) | repeaters, `DMR Capable`, `DMR ID`, `DMR Color Code` | `CACHE_TTL`               | see constraints below                                                                                   |
| Club and network web pages | Scrape (jsoup)                                                      | per-repeater TG plans, local nets                    | `PERSIST`                 | one plugin per site; brittle by nature                                                                  |
| NEDECN (nedecn.org)        | Scrape (jsoup, `source-nedecn`)                                     | New England DMR repeaters with timeslot/talkgroup plans | `PERSIST`                 | index table plus one page per repeater; robots.txt has no rules (checked 2026-12-13); weekly; trustee contact details not kept (ADR-0040) |
| Generic CSV                | Import                                                              | repeaters, channels, TGs with a column-mapping step  | `PERSIST` (owner-private) |                                                                                                         |
| AnyTone CPS CSV export     | Import                                                              | an existing codeplug as a starting point             | `PERSIST` (owner-private) | `source-anytone-import`: a ZIP of the export folder; same format as the AnyTone target, in reverse (ADR-0041) |
| qdmr YAML                  | Import                                                              | an existing codeplug                                 | `PERSIST` (owner-private) | same format as the qdmr target, in reverse                                                              |
| CHIRP CSV                  | Import                                                              | analog channels                                      | `PERSIST` (owner-private) | `source-chirp-import`: FM and NFM; `+`, `-` and `split` give repeaters; Tone, TSQL, DTCS and Cross tones (ADR-0041) |

### RepeaterBook constraints (from its API wiki)

- Access needs approval; commercial use needs paid access. Approval covers this
  specific application only.
- A server-side app gets a shared `app_` token sent as `X-RB-App-Token`; it must stay
  server-side.
- A unique User-Agent with an app identifier and a contact email is required.
- Back off on 429 and honour `Retry-After`; treat any redirect on an authenticated call
  as a stop.
- Codeplug and radio-programming tools are a likely-approved use. Clients may cache
  only the minimum needed.
- **Not permitted without written consent:** offline databases, mirrors, bulk exports,
  redistribution, public directories or maps. So RepeaterBook data does not go into
  the shared pool; it is fetched per generation for the recipe's area.
- Public-facing apps must credit RepeaterBook and link to RepeaterBook.com.

Source: [RepeaterBook API wiki](https://www.repeaterbook.com/wiki/doku.php?do=export_raw&id=api)

## Targets (output plugins)

| Target                        | Output                                                                                             | Radios covered                                                                                                                                                                                   | Priority | Notes                                                                                                                                                                                                                                                                  |
| ----------------------------- | -------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | -------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| qdmr YAML                     | one `.yaml` codeplug                                                                               | many, via qdmr and `dmrconf`: AnyTone D868/D878/D578 family, Radioddity GD-77/GD-73, RD-5R, TYT/Retevis MD-390/UV380/UV390/MD-2017, BTECH DM-1701/6x2, Baofeng DM-32UV, OpenGD77-family firmware | 1        | highest coverage per unit of work; qdmr also writes to the radio. GPL-3.0 tool, but we only emit its file format. Target qdmr 0.15.x (0.15.1 latest, 2026-12-07); DM-32UV supported since 0.14. Format: [manual ch. 3](https://static.dm3mat.de/qdmr/manual/ch03.html) |
| GD-168 CPS CSV set (`target-anytone-cps`, profile `gd168`) | ZIP of the AnyTone CSV set and a `codeplug.LST` for the CPS's import, with an optional base export carrying the settings files (step 5e, ADR-0030, ADR-0033); also through qdmr as `d168uv` (5a) | GD-168 (an AnyTone AT-D168UV) |
| Radioddity DB25-D CPEditor `.json` (`target-cpeditor`, profile `db25d`) | a whole CPEditor codeplug built from an uploaded base `.json`, its contacts, RX groups, scan lists and zones replaced (step 5f, ADR-0030, ADR-0034); Radioddity's CPS dropped CSV import in 9.2.40 | DB25-D |
| DM-32UV CPS CSV set (`target-dm32uv-cps`) | ZIP of the DM-32UV CPS's import CSVs: channels, zones, talkgroups, RX group lists, scan lists, the DMR ID list and, with contacts, the digital contacts (step 5c, ADR-0030) | Baofeng DM-32UV |
| RadioFoundry Codeplug Editor (qdmr profile `radiofoundry`) | the qdmr YAML codeplug, a RadioID-style `radioid-users.csv` for the DMR ID database and a README (step 5d, ADR-0031) | radios running [RadioFoundry](https://github.com/RadioFoundry/RadioFoundry) firmware, such as the Baofeng DM-32UV |
| AnyTone CPS CSV set           | ZIP of CPS import CSVs (channels, zones, talkgroups, scan lists, RX group lists, digital contacts) | AT-D878UV/UVII, AT-D578UV                                                                                                                                                                        | backlog  | column layout varies by CPS version: one writer per CPS version                                                                                                                                                                                                        |
| OpenGD77 CPS CSV              | ZIP of CSVs                                                                                        | GD-77, DM-1801, RD-5R and others on OpenGD77 firmware                                                                                                                                            | backlog  |                                                                                                                                                                                                                                                                        |
| TYT/Retevis CPS CSV or editcp | CSV / JSON                                                                                         | MD-380/390, MD-UV380/390                                                                                                                                                                         | later    |                                                                                                                                                                                                                                                                        |
| dmrconfig `.conf`             | text                                                                                               | radios supported by dmrconfig                                                                                                                                                                    | later    |                                                                                                                                                                                                                                                                        |
| CHIRP CSV                     | CSV                                                                                                | analog-only radios                                                                                                                                                                               | later    | analog subset of the IR                                                                                                                                                                                                                                                |

Sources: [qdmr on GitHub](https://github.com/hmatuschek/qdmr),
[dmrconf man page](https://manpages.ubuntu.com/manpages/noble/man1/dmrconf.1.html),
[AnyTone D878UV codeplug notes](https://dmr-tools.github.io/codeplugs/d878uv_4.00.html),
[RATS DMR generator (prior art)](https://codeplugs.rats.net/dmrgenerator),
[BridgeCom contact list import guide](https://www.bridgecomsystems.com/blogs/bridgecom-tx-rx-blog/how-to-import-the-digital-contact-list)

## Selection and expansion (core, not plugins; ADR-0011)

- **Area filter** (selection): radius from a point, or state/county/region list.
- **Network filter** (selection): BrandMeister, TGIF, c-Bridge, local, analog.
- **TG expansion** (expansion step): one channel per repeater × talkgroup × timeslot
  from the repeater's static plan, or a user-defined TG list. M1 rules in ADR-0013.

## Transforms (middle plugins), initial set in `transform-core`

Transforms run on the IR after expansion. They read a channel's city, network or
location through `TransformContext.candidate(id)`.

Planned in M4 (ADR-0029); fitting to the device's limits is a core step after them, not
a transform.

- **Zones** (`transform-zones`): by site (`{region} {city}`, the default), city, region,
  network, band, or one zone; simplex in a zone of its own. A fixed user layout and
  county (no source has counties) are later candidates. Done in step 4c; repeaters of
  one city share a site zone. Zone rules (step 14a, ADR-0049) rename zones by regular
  expression, one `pattern => replacement` per line; a renamed zone keeps its id.
- **Channels** (`transform-names`; named Names before 0.3.1): a template over `{name}`, `{city}`, `{callsign}`,
  `{tg}`, `{tgnum}`, `{ts}`, `{band}`, `{mode}` with abbreviation rules, fitted to the
  device's name length. Done in step 4b: DMR and FM repeater channels have separate
  templates (defaults `{tg}` and `{name}`); simplex channels keep their names. Channel
  rules (step 14a, ADR-0049) rename every channel, simplex too, by regular expression before
  the name is fitted, each rule limited to a mode and to zones by pattern before `::`, such as
  `FM ^VT :: Parrot => Prt`.
- **Scan lists** (`transform-scan-lists`): one per zone, or none. Done in step 4c. Step 15a
  (ADR-0050) adds lists per network, per band, or one list `All`; filters on which channels
  are scanned, by mode (DMR or FM), by a pattern on zone names, and by patterns on channel
  names to keep or leave out, such as `(?i)parrot|tac`; and scan list rules in the zone rules'
  syntax, a renamed list keeping its id. Run it after Zones and Channels.
- **Order** (`transform-order`): stable ordering, so that small data changes give small
  codeplug diffs. Done in step 4d.
