# ADR-0034: The DB25-D CPEditor codeplug

- Status: accepted (2026-12-13)
- Date: 2026-12-13

## Context

ADR-0030 planned a `target-cpeditor` target with a `db25d` profile. Radioddity's CPS for the
DB25-D dropped CSV import, and qdmr does not support the radio, so the owner programs it with
CPEditor. CPEditor saves a whole codeplug as one `.json` file. ADR-0030 settled that the target
builds this file from a base the owner uploads, their own codeplug, and replaces the codeplug's
own sections. It left the layout and the radio's limits to this step.

The layout comes from the owner's CPEditor files, read in place:

- `Contacts` (`ID`, `Name`, `DMR ID`, `Type`), `RX groups` (`Name` and contact names),
  `Scan lists` (members named by zone and channel), and `Zones`, each holding its channels.
- A channel is a 30-field object. Frequencies and color codes are numbers, other values are
  strings. Channel IDs count from 1 in each zone, so a channel in two zones is written twice.
- `APRS` names its DMR channels by zone and channel number (65535 for none).
- Files are UTF-8 JSON with two-space indents, `"name": value`, and no final newline.

The limits come from the DB25-D extended manual v3.0 (chapters 12 and 13, and the
specifications) and the owner's files:

- 4000 channels and 250 per zone;
- 250 scan lists of 50 channels;
- 100 RX group lists;
- a contact list of 2000 talkgroups and private contacts together;
- names of 10 characters, as the owner's files confirm;
- low and high power only.

The manual's specification table gives 16 zones, but the owner's codeplug has 21, so that
number is wrong for the current firmware. The manual gives no limit for talkgroups per RX
group list.

## Decision

1. **Output:** `codeplug.json`, the base with the generated sections in it, and a `README.txt`.
2. **The base is required** (a `baseCodeplug` upload, `.json`). A generation without one is
   refused before it starts, by the existing required-upload check. A base without the four
   sections, or not valid JSON, fails the run. A base from another model is used with a
   `BASE_MODEL` warning.
3. **What is replaced:**
    - `Contacts`, `RX groups`, `Scan lists` and `Zones`, each in its place in the file;
    - `Basic parameters`: `Radio name` (the callsign, up to 16 characters) and `DMR ID`.

    Everything else is kept exactly as it was, in the base's order.

4. **APRS DMR channels** that name a zone and channel are set to none, with an
   `APRS_CHANNEL_RESET` warning. The generated zones would make the old numbers point at
   other channels.
5. **Every channel in a zone:** channels in no zone go to added zones `Other`, `Other 2`, and
   so on, each up to the profile's channels per zone, with a `ZONE_ADDED` entry. Scan list
   members are named by the first zone that holds the channel.
6. **Contacts:**
    - The talkgroups come first, `Group`, `Private` or `All` by their call type.
    - The recipe's private contacts follow, named by callsign, until the list holds 2000.
    - The rest are left out with a `CONTACTS_CUT` warning.
    - Talkgroup and contact names are unique together, because channels name their contact.
7. **Names:**
    - Every name is plain ASCII, at most 10 characters, and unique within its kind (see
      decision 6 for contacts).
    - `NameFit` shortens names and makes them unique. Each change to a channel, zone, scan
      list, RX group list or talkgroup name is reported as `CPE_NAME`.
8. **Channel values:**
    - Type `DIGITAL` or `ANALOG`.
    - Power: `LOW` for min and low, `HIGH` for mid, high and max. Each mapping is reported as
      `POWER_MAPPED`.
    - `DMR Mode`: `Simplex` when receive and transmit are equal, else `Double Slot`.
    - Timeslot `TS1` or `TS2` for both receive and transmit. Color code for both receive and
      transmit.
    - Bandwidth `25KHz` for wide analog, else `12.5KHz`.
    - Tones as type `OFF`, `CTCSS` or `DCS`, with value `0`, `100.0`, `023`, or `023I` for
      inverted DCS.
    - Analog channels: `TS1`, color code 1, and contact and RX group `OFF`.
    - The other fields take the values the owner's files use on nearly every channel:
      `PATCS`, `UNCONFIRMED`, `IMPOLITE`, `OFF` and `0`.
9. **Scan lists:** Talkback `On`, Scan TX Mode `Current Channel`, no appointed channel.
10. **The `db25d` profile:**

    | Limit                        | Value         |
    | ---------------------------- | ------------- |
    | Channels                     | 4000          |
    | Zones                        | 250           |
    | Channels per zone            | 250           |
    | Scan lists                   | 250           |
    | Channels per scan list       | 50            |
    | RX group lists               | 100           |
    | Talkgroups per RX group list | 32            |
    | Talkgroups                   | 2000          |
    | Contacts                     | 2000          |
    | Names                        | 10 characters |

    The zone count and the talkgroups per RX group list are not confirmed by any source. The
    owner checks them in CPEditor.

11. **The read-back test.** The CPEditor import plugin (ADR-0021) reads the golden output
    back to the same repeaters, simplex channels and talkgroup assignments.

## Consequences

- CPEditor opens the output like any codeplug it saved. The owner's settings, quick messages,
  buttons, encryption and APRS settings stay as they were in the base.
- These spellings are taken from no file and are unconfirmed:
    - the inverted DCS spelling (`023I`);
    - the `Private` and `All` contact types;
    - the 250-zone limit;
    - the 32 talkgroups per RX group list.

    They are manual checks, and the README warns about the DCS spelling.

- APRS channels chosen in the base must be chosen again after a generation.
- The radio's Ham contacts database (300,000 entries) is not in CPEditor's `.json`. The README
  points to CPEditor's own download of it. Recipe contacts reach the radio only through the
  2000-entry contact list.

## Alternatives considered

- **Write the codeplug without a base:** rejected in ADR-0030. The file holds device info and
  dozens of settings the generator does not know.
- **Keep the base's contacts, RX groups or scan lists alongside the generated ones:** names
  would collide, and lists in the base would refer to channels that no longer exist.
- **The manual's 16 zones:** the owner's own codeplug already uses 21.
- **Fail when private contacts overflow the list:** cutting with a warning matches how the other
  targets treat device limits.
