# ADR-0030: Targets for the owner's other radios

- Status: accepted (2026-12-12)
- Date: 2026-12-12
- Deciders: owner, Claude

## Context

M5 gives the owner's other radios their own output (PLAN.md §12, ADR-0006): the
Radioddity GD-168 and DB25-D, both left "to be researched" in SOURCES-AND-TARGETS.md. The
M5 planning pass looked at the owner's own exports and manuals (read in place, nothing
copied into the repository) and at qdmr 0.15.1's source:

- **The GD-168 is an AnyTone AT-D168UV.** Its codeplug file header reads `D168UV`, and
  qdmr 0.15.1 supports it as `d168uv`, with limits in `lib/d168uv_limits.cc`: 4,000
  channels, 250 zones, 250 scan lists of 31 channels, 250 RX group lists of 64
  talkgroups, 10,000 talkgroups, 16-character names, power high or low. The GD-168
  manual allows 160 channels per zone, where qdmr allows 250.
- **The GD-168's own CPS imports the AnyTone CSV set.** An `.LST` file numbers the CSV
  files to read (`Channel.CSV`, `RadioIDList.CSV`, `Zone.CSV`, `ScanList.CSV`,
  `TalkGroups.CSV`, `ReceiveGroupCallList.CSV`, `DigitalContactList.CSV` and 21 others
  for settings the generator does not own).
- **The DB25-D has no qdmr support, and Radioddity's CPS dropped CSV import** in version
  9.2.40 (the DB25-D extended manual, chapter 13). The owner programs it with CPEditor,
  whose save file is a `.json` codeplug; the CPEditor import plugin (ADR-0021) already
  reads it.
- **The DM-32UV's own CPS imports a CSV set** (`channels`, `zones`, `talkgroups`,
  `rxgrouplist`, `scanlist`, ...), as the owner's factory export and conversion script
  show. With qdmr not running on the owner's machine yet, this is the way to program the
  DM-32UV now; the on-air checks of M1, M2 and M4 wait on it.

## Decision

1. **Four outputs in M5**, the owner's choices of 2026-12-12:
    - **GD-168 through qdmr:** a `d168uv` device profile on `target-qdmr` with the
      limits above, channels per zone at the GD-168 manual's 160.
    - **DM-32UV CPS CSV** (`target-dm32uv-cps`): the CSV set in the layout of the
      DM-32UV CPS's own export, with the DM-32UV profile's limits.
    - **GD-168 CPS CSV** (`target-anytone-cps`, profile `gd168`): the codeplug CSVs above
      and an `.LST` listing them. If the CPS refuses an `.LST` without the settings files,
      the target copies them from a base export the owner uploads (decision 2).
    - **DB25-D CPEditor JSON** (`target-cpeditor`, profile `db25d`): a whole `.json`
      codeplug that CPEditor opens like any saved file, built from a **base `.json`** the
      owner uploads once (their own codeplug), with its channels, zones, talkgroups, RX
      groups, scan lists and contacts replaced and every other setting kept.
2. **Per-target settings in recipes.** A recipe's target can carry its plugin's
   parameters (ADR-0018), including an uploaded base file, stored with the recipe target
   and given to the plugin as `TargetContext.params`. Base files are kept like source
   uploads, private to their owner, and removed with the recipe.
3. **Profiles carry the limits**, as ADR-0029 settled; each target's step reads them from
   the radio's manual, its CPS or qdmr, and records the source in the step's amendment.
4. **Goldens and a round trip for every target.** Each target has golden files from a
   made-up recipe; the CPEditor target is also read back by the CPEditor import plugin to
   the same repeaters. The owner's manual check for each is to import or open the output
   in the radio's CPS (or qdmr), write it to the radio and use it on air.
5. **Order of the steps:** the qdmr `d168uv` profile first (small), then per-target
   settings, then the DM-32UV CPS target (it unblocks the waiting on-air checks), the
   GD-168 CPS target and the DB25-D CPEditor target.

## Consequences

- The owner can program all three radios without qdmr; with qdmr, the DM-32UV and the
  GD-168 have two routes each, which check each other.
- A base-file target depends on the CPS version that wrote the base; the target keeps
  every unknown field of the base as it was, so a newer CPS's additions survive.
- Native CSV formats differ in small ways between CPS versions; a refused import is
  reported by the owner's manual check and fixed in the target, not guarded by a version
  table.

## Alternatives considered

- **GD-168 through qdmr only:** small, but the GD-168 cannot be programmed until qdmr
  runs on the owner's machine. The owner chose both.
- **CPEditor channel CSV for the DB25-D:** no source confirms CPEditor imports it, and a
  CSV leaves contacts, RX groups and scan lists out. Rejected for the `.json`.
- **A DB25-D codeplug written from scratch, without a base file:** the `.json` holds radio
  settings the generator does not model; reproducing them invites a codeplug that loads
  but behaves differently. Rejected.

## Amendments

- 2026-12-12, step 5a (implementation notes; no decision changes): the `d168uv` profile on
  the qdmr target uses qdmr 0.15.1's limits (4,000 channels, 250 zones, 250 scan lists of
  31, 250 RX group lists of 64, 10,000 talkgroups, 500,000 call-sign entries, 16-character
  names), with 160 channels per zone from the GD-168 manual rather than qdmr's 250. The
  radio has only low and high power, so the qdmr target writes Min and Low as Low, and
  Mid and Max as High, for that profile, with one `POWER_MAPPED` report entry per level
  changed. `README.txt` names `dmrconf write-db --radio=d168uv`.
- 2026-12-12, step 5b (implementation notes; no decision changes): target plugins may now
  declare `Upload` parameters, as sources could. A target's value settings live in the
  recipe's spec (`targetSettings`, keyed `plugin/profile`) and are checked against the
  plugin's parameters when saved. Uploaded files are recorded in `recipe_file` (migration
  V9) and kept under `dmr.recipe.file-dir` (`/data/uploads/recipes` in the `uploads`
  volume), one per target and key, up to `dmr.recipe.max-file-size` (5 MB); a new upload
  replaces the old one. The plugin reads a file through `TargetContext.file(key)`.
  Generating is refused, naming the target, while its settings are invalid or a required
  file is missing. Taking a target off a recipe removes its settings and files, and
  deleting the recipe removes all of them. The recipe page has a Target settings card,
  shown when a target has settings; the REST API has
  `PUT /api/recipes/{id}/targets/{plugin}/{profile}/settings`,
  `PUT` and `DELETE .../files/{key}`, and `GET /api/recipes/{id}/files`.
- 2026-12-13, step 5c (implementation notes; no decision changes): `target-dm32uv-cps`
  writes `dmrids.csv`, `talkgroups.csv`, `rxgrouplist.csv`, `channels.csv`, `zones.csv`,
  `scanlist.csv` and, when the recipe has contacts, `csvcontacts.csv` (streamed), plus a
  `README.txt` with the import order. Columns, value spellings, LF line endings and the
  trailing `|` of RX group and scan list members follow the owner's factory CPS export of
  2026-12-05; fields the codeplug does not carry keep the factory channels' values
  (digital TX Admit `Always`, analog `Allow TX`, squelch 3). Every channel transmits with
  one DMR ID entry named after the callsign. The profile's limits are qdmr's DM-32UV
  limits, as for `target-qdmr`'s `dm32uv`. Because the CPS links records by name, the
  target makes every name plain ASCII without `,`, `|` or `"`, and unique within its kind
  (`~2` suffixes), reporting each change as `CPS_NAME`; min and max power become low and
  high (`POWER_MAPPED`). Contact fields follow qdmr's DM-32UV call-sign database lengths
  (callsign 8, others 16), with the callsign in the CPS's "Repeater" column.
  **Unverified until the owner's CPS import:** tones are written `100.0` (CTCSS) and
  `D023N` / `D023I` (DCS); no CPS export with a tone was available, and the public DM-32UV
  tools seen do not show one either. The callsign column and the scan-list/channel import
  order are also checked then.
