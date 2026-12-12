# ADR-0023: How the qdmr target writes its YAML

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context

Step 1f writes the codeplug IR as qdmr's extensible YAML. ADR-0014 already settled that the
file is written by hand in a fixed order, so the golden files cannot drift with a YAML
library's formatting, and ADR-0015 that DMR user contacts go to qdmr's call-sign database,
not the codeplug. qdmr documents its YAML only loosely and has no 0.15 example file, so
the details below were taken from the qdmr v0.15.1 sources (`lib/channel.hh`,
`lib/signaling.cc`, `lib/config.cc`) and its test and example files.

## Decision

1. **Version.** The file says `version: 0.15.1`, the release qdmr writes as its own version.
2. **Sections.** In this order: `settings`, `radioIDs`, `contacts`, `groupLists`, `channels`,
   `zones`, `scanLists`. An empty section is written as `[]`. Positioning, roaming, SMS and
   encryption are left out; qdmr uses its defaults.
3. **Settings.** `introLine1` is the first intro line, or the callsign; `introLine2` the
   second, or empty. One DMR radio id `id1` from the operator's callsign and DMR ID, which
   is `defaultID`. Mic level 3, speech off, power High, squelch 1, VOX 0: qdmr's own example
   values, to be tuned in the device profiles of later steps.
4. **Ids.** qdmr's own short ids numbered in IR order (`ch1`, `cont1`, `grp1`, `zone1`,
   `scan1`), not the IR's stable ids. The same IR still gives the same file; the stable
   ids stay in the generation report.
5. **Channels.** `dmr:` for a digital channel, `fm:` for an analog one. Both carry id, name,
   RX and TX frequency, `rxOnly: false`, power (`Min`, `Low`, `Mid`, `High`, `Max`) and, when
   set, `scanListRef`. A DMR channel adds `admit: ColorCode`, color code, `timeSlot`
   (`TS1`/`TS2`) and, when set, `groupList` and `contact`. An FM channel adds
   `admit: Always`, `rxTone`, `txTone` and `bandwidth` (`Narrow`/`Wide`). Timeout, VOX,
   squelch and radio id per channel are left to qdmr's defaults.
6. **Values.** Frequencies in megahertz with as many decimals as needed, at least one
   (`439.5625 MHz`). No tone is `~`, CTCSS `{ctcss: 67.0 Hz}`, DCS `{dcs: n023}` or, inverted,
   `{dcs: i023}`, as qdmr itself writes them. Every name is double-quoted, so no name can
   read as a number, a flag or YAML syntax.
7. **Zones** fill list `A` only; `B` is empty. Dual-watch zone layouts can come with
   device profiles later.
8. **Contacts.** Private contacts passed to the target are not written; the report gets
   one `CONTACTS_NOT_WRITTEN` entry with their number until M2 writes the call-sign
   database (ADR-0015).
9. **Device profile.** One profile, `qdmr-generic`, "Any radio qdmr supports", with no
   limits: qdmr checks the radio's limits itself when it writes. Radio-specific profiles
   (such as the DM-32UV) come with the milestones that need them.
10. **File.** `codeplug.yaml` in the ZIP, changeable with `dmr.plugins.target-qdmr.file-name`.

## Consequences

- The golden files are exact bytes; any change to the writer shows up as a golden diff to
  review and copy over (the test leaves the new output in `build/golden-actual/`).
- Leaving optional keys out keeps the file short and lets newer qdmr releases supply their
  defaults, at the cost of trusting those defaults until a device profile sets them.
- Whether qdmr 0.15.1 opens the file cleanly can only be checked by hand (the step's
  [manual] check); the tests check the YAML parses and every reference resolves.

## Alternatives considered

- Writing `version: 0.14.1` like qdmr's example files: they predate 0.15, and qdmr reads an
  older version with compatibility shims the file does not need.
- Writing every key with qdmr's `!<!default> ""` tag, as qdmr does when it saves: longer
  files and goldens tied to one qdmr release's set of keys.
- Using the IR's stable ids as qdmr ids: valid, but long and unlike what qdmr writes.
- Quoting names only when YAML needs it: shorter, but a missed rule is a broken file.

## Amendments

- 2026-12-11, step 2b (ADR-0025): contacts are written to `callsign-db.json` with a
  `README.txt`, replacing the `CONTACTS_NOT_WRITTEN` entry, and a `dm32uv` profile for the
  Baofeng DM-32UV joins `qdmr-generic`.
