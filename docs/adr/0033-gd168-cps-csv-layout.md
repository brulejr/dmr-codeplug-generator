# ADR-0033: The GD-168 CPS CSV set

- Status: accepted (2026-12-13)
- Date: 2026-12-13

## Context

ADR-0030 planned a `target-anytone-cps` target with a `gd168` profile. The target writes
the CSV set the Radioddity GD-168's own CPS imports through an `.LST` file. ADR-0030 left
two things to this step: the exact layout, and what to do if the CPS refuses an `.LST`
without its 21 settings files.

The owner's CPS export of 2026-10-23 was read in place and nothing was copied. It shows:

- The `.LST` has a first line with the file count (28), then one `n,"File.CSV"` line
  per file. The codeplug files have these numbers:

    | No. | File                       |
    | --- | -------------------------- |
    | 0   | `Channel.CSV`              |
    | 1   | `RadioIDList.CSV`          |
    | 2   | `Zone.CSV`                 |
    | 3   | `ScanList.CSV`             |
    | 5   | `TalkGroups.CSV`           |
    | 8   | `ReceiveGroupCallList.CSV` |
    | 15  | `DigitalContactList.CSV`   |

- Every file is ASCII, with CRLF line endings, every field in double quotes, and a
  header row.
- `Channel.CSV` has 61 columns. Channels refer to talkgroups ("Contact"), radio IDs,
  scan lists and RX group lists by name, with "None" for no list. Member lists in
  `Zone.CSV`, `ScanList.CSV` and `ReceiveGroupCallList.CSV` are names joined by `|`.
- Value spellings seen in the export: "D-Digital", "A-Analog", "12.5K", "25K", "High",
  "Turbo", "Group Call", "Private Call", "Off", and a slot of "1" or "2".
- The power levels are Low, Middle, High and Turbo (owner, 2026-12-13, from the CPS's
  list; the manual names them low, middle, high and super high). qdmr limits the
  D168UV to low and high; the CPS does not.
- Names are 16 characters at most. Contact fields are cut at 16 characters.

## Decision

1. **Files.** The target writes these files, and an `.LST` named `codeplug.LST` listing
   them under the export's numbers:
    - `Channel.CSV`, `RadioIDList.CSV`, `Zone.CSV`, `ScanList.CSV`, `TalkGroups.CSV` and
      `ReceiveGroupCallList.CSV`;
    - `DigitalContactList.CSV` when the recipe has contacts.

    It also writes a `README.txt` with the import steps. Every file follows the export's
    form: ASCII, CRLF, all fields quoted, header first.

2. **Names.** Every name is plain ASCII without `,`, `|` or `"`, unique within its kind,
   and at most 16 characters, with a `CPS_NAME` report entry for each change. The
   DM-32UV CPS target (step 5c) does the same, because the CPS links records by name.
3. **Channels.** The target fills these columns:
    - name, the receive and transmit frequencies (five decimals), the type and the power;
    - the bandwidth: 12.5K for DMR, and the IR's bandwidth for FM;
    - the tones, as "Off", `88.5` or `D023N` / `D023I`;
    - for DMR, the talkgroup, the color code (both "RX Color Code" and "TxCc") and the
      slot;
    - the radio ID (the radio's callsign as `RadioIDList.CSV` names it), the scan list
      and the RX group list.

    Every other column takes the value the export shows for a channel made in the CPS.
    An FM channel names the first talkgroup as its "Contact", as the export's FM
    channels do. If the codeplug has no talkgroup at all, the target adds `Local`
    (group call 9) so that this reference is valid, with a report entry.

4. **Power.** Power maps as follows. Min becomes Low, with a `POWER_MAPPED` entry; the
   other levels map directly.

    | IR power | CPS    |
    | -------- | ------ |
    | min      | Low    |
    | low      | Low    |
    | mid      | Middle |
    | high     | High   |
    | max      | Turbo  |

5. **Lists.**
    - **Zones:** each zone's A and B channels are its first channel.
    - **Scan lists:** scan mode, priority channel select and both priority channels are
      "Off", the revert channel is "Selected", and the times are the export's (1.5, 2.5,
      2.9, 2.9).
    - **Talkgroups:** group or private call, with call alert "None".
    - **Contacts:** "Private Call", call alert "None". The callsign is cut at 8
      characters and the other fields at 16. They are streamed, never held in memory.
6. **The `gd168` profile** has the same limits as `target-qdmr`'s `d168uv` (ADR-0030):
    - 4,000 channels;
    - 250 zones of 160 channels;
    - 250 scan lists of 31 channels;
    - 250 RX group lists of 64 talkgroups;
    - 10,000 talkgroups;
    - 500,000 contacts;
    - 16-character names.
7. **Optional base export.** The target has one setting, a base export: a ZIP of a CPS
   export folder, uploaded on the recipe page (ADR-0030 decision 2; owner, 2026-12-13).
    - With one, the ZIP's own `.LST` decides the files and their numbers. Its settings
      files are copied unchanged, and the generated files replace their counterparts.
    - If the recipe has no contacts, the base export's `DigitalContactList.CSV` is
      kept, so a codeplug written from it leaves the radio's contacts as they were.
    - A base ZIP without an `.LST` is reported and ignored.
    - Without a base export, only the generated files are listed.

## Consequences

- The GD-168 can be programmed from its own CPS, without qdmr, and the two routes check
  each other.
- Two things wait for the owner's import:
    - Tone spellings: the export has no channel with tones.
    - Whether the CPS takes an `.LST` that lists only the generated files under their
      export numbers. If it does not, the base export is the way, and the README says so.
- The `DMR MODE` column is "1" for every channel, as in the export, simplex included.
  If the CPS treats simplex DMR channels differently, that shows on air.

## Alternatives considered

- **Number the `.LST` entries 0 to 6**: the export suggests the numbers name the file
  kinds, so renumbering could make the CPS read a file as the wrong kind.
- **Always require a base export**: it makes the target unusable until the owner
  uploads one, and ADR-0030 kept it optional.
- **qdmr's two power levels**: the CPS offers four, and the owner's codeplug uses Turbo.
