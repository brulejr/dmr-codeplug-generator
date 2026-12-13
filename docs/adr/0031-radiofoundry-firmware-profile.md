# ADR-0031: A qdmr profile for radios running RadioFoundry firmware

- Status: accepted (2026-12-13)
- Date: 2026-12-13
- Deciders: owner, Claude

## Context

The owner wants to program a Baofeng DM-32UV that runs [RadioFoundry](https://github.com/RadioFoundry/RadioFoundry),
MIT-licensed open firmware for low-cost DMR radios. The project's own documents (read 2026-12-13) say:

- The DM-32UV is supported, with FM and DMR voice working on air
  ([README](https://github.com/RadioFoundry/RadioFoundry), [radiofoundry.org](https://radiofoundry.org/)).
- The recommended programming tool is the web Codeplug Editor at <https://radiofoundry.org/codeplug/>. It runs in
  Chrome or Edge, reaches the radio over the programming cable (Web Serial), and opens and saves qdmr 0.15 YAML
  ([docs/spec/qdmr-yaml.md](https://github.com/RadioFoundry/RadioFoundry/blob/main/docs/spec/qdmr-yaml.md)).
  qdmr itself is an alternative. Neither the stock DM-32UV CPS nor its CSV files apply to RadioFoundry.
- The editor's limits are the same on every RadioFoundry radio (`site/static/js/codeplug/records.js`): 1,024
  channels, 68 zones of 80 channels, 1,024 contacts, 76 RX group lists of 32 contacts, 16-character names, an
  8-character radio name and 16-character boot lines.
- Importing qdmr YAML replaces the channels, zones, contacts, RX group lists, radio name and boot text. It keeps the
  radio's other settings and its DMR ID database. The editor drops scan lists (the firmware scans a zone), reads the
  boot text only from qdmr's `settings.boot` block (not the older `introLine1`/`introLine2`), and reads DCS tones in
  qdmr's `n023`/`i023` form as well as numbers.
- The DMR ID Database tab builds the database from RadioID.net, through its API or from a `user.csv` file. The file
  reader (`site/static/js/codeplug/sources/radioid.js`) takes RadioID's column names with or without a header row,
  and quoted fields. qdmr's `callsign-db.json` is not read. The editor cuts a database too big for the radio when it
  writes.

The owner chose to build this next, as step 5d, before the GD-168 and DB25-D CPS targets (now 5e and 5f). Their
DB25-D stays on stock firmware, so the CPEditor step stays.

## Decision

1. **A device profile on the qdmr target, not a new plugin.** The editor's input is a qdmr YAML file, so the qdmr
   target gains a profile `radiofoundry`, "RadioFoundry firmware (e.g. Baofeng DM-32UV)". It is radio-neutral
   because the editor's limits are, so it also fits other RadioFoundry radios.
2. **Limits** are the editor's: 1,024 channels; 68 zones of 80 channels; 1,024 talkgroups; 76 RX group lists of 32;
   16-character names. No contact cap: the editor fits the ID database to the radio.
3. **What the profile writes differently from other qdmr profiles:**
    1. The boot text goes in `settings.boot` (`message1`, `message2`), qdmr 0.15's own form, which the editor reads.
       Other profiles keep `introLine1`/`introLine2` and their goldens unchanged.
    2. No scan lists, and channels name none. The run report says how many were dropped (`SCAN_LISTS_DROPPED`).
    3. Contacts go to `radioid-users.csv`, in the columns of RadioID's `user.csv`
       (`RADIO_ID,CALLSIGN,FIRST_NAME,LAST_NAME,CITY,STATE,COUNTRY`), not `callsign-db.json`.
    4. A `README.txt` is always written. It gives the editor steps: read the radio, open `codeplug.yaml`, import
       `radioid-users.csv` on the DMR ID Database tab, write.
4. **Power levels** are written as for other profiles (`Min`..`Max`). The firmware maps qdmr's levels onto the
   radio's own.

## Consequences

- The owner can program the DM-32UV from a browser, without qdmr or a Windows CPS, which also unblocks the on-air
  checks M1, M2 and M4 wait on.
- The generated file stays valid qdmr YAML, so qdmr can open it too.
- The DMR ID database depends on the editor's import of a file. If the editor's columns change, the README's step
  fails visibly; the editor can also fetch from RadioID itself.
- Not verified by our tests: the editor's actual import. Our tests check the file against the editor's published
  spec; the owner's manual check opens it in the editor.

## Alternatives considered

- **A separate `target-radiofoundry` plugin.** It would need the qdmr YAML writer from another plugin module, or a
  copy of it. Rejected: same format, so a profile is less code.
- **Writing the editor's CSV tables or a codeplug image.** The CSV tables have no published spec yet, and an image
  ties us to the firmware's memory layout, which the project calls a draft. Rejected for now.
- **Only the generic qdmr profile.** It would write scan lists the editor drops, boot text it ignores, and a contacts
  file it cannot read. Rejected.

## Amendments
