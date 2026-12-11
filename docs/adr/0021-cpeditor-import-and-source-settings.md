# ADR-0021: The CPEditor import, and source settings from plugin parameters

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context

The owner keeps their codeplugs in CPEditor, which edits Radioddity radios such as the
DB25-D. Converting those files to the CSV format of PLAN.md §6.4 with a script was rejected:
reading a native format and normalizing it is what a source plugin is for. Step 1d adds that
plugin, and with it the forms that set a source's parameters, which the CSV import never
needed.

CPEditor saves two forms of the same codeplug:

- a **JSON codeplug**: `Zones`, each with its `Channels`, plus a `Contacts` list that gives each
  channel's `Contact Name` its talkgroup number;
- a **CSV channel export**: one row per channel and zone, with the contact's DMR ID and type in
  the row.

A codeplug is organized for the radio, not for a repeater list. It has one channel per
talkgroup, so one DMR repeater appears as a dozen channels. A repeater can be listed in more
than one zone (the owner keeps a "Testing" zone). One frequency pair can be two different
repeaters in two places. Channels carry no callsign, position or network.

The owner decided two points (2026-12-11): a "Zones to skip" setting for zones such as
"Testing", with the most common value winning (and a warning) where kept channels still
disagree; and DMR repeaters named from the zone's town, band and mode, such as "Burke UHF DMR".

## Decision

1. **One plugin, `source-cpeditor-import`, for both forms.** The upload's content decides the
   reader: a file starting with `{` is the JSON codeplug, anything else the CSV export. Both
   readers produce the same channel model, so one grouping step serves both, and the two forms
   of one codeplug import to the same pool rows.
2. **Repeaters are frequency pairs, split by place.** Channels whose receive and transmit
   frequencies differ are grouped by that pair. Zones naming different places (`NH Campton`,
   `MA Chelmsford`) hold different repeaters even on the same pair. A channel in a zone
   without a place joins the pair's repeater with its color code, or else the first one.
   Channels with equal frequencies are simplex channels, one per frequency and mode.
3. **The mode follows the channels**: digital only is DMR, analog only is FM, both on one
   pair is MIXED.
4. **Where channels of one repeater disagree** (color code, tones), the most common value
   wins, the first one listed on a tie. The run warns, naming the zones on each side.
5. **Places from zone names**: a zone starting with a US state or Canadian province code is a
   town in it: `VT Burke` is Burke, VT, US. Other zone names give no place.
6. **Names**:
    - DMR: town, band and mode, such as `Burke UHF DMR` (`DMR/FM` for MIXED);
    - FM: the channel's own name;
    - DMR without a place: its first channel's name.
7. **Callsigns** come from channel names when one holds a callsign pattern (`K1ABC Hill`);
   otherwise none, to be added in the pool (step 1e).
8. **Talkgroup plans** come from digital channels whose contact is a group call: the contact's
   number, on the channel's receive timeslot. Talkgroups are named from the contact, without
   a leading number equal to the talkgroup's (`9 Local` is `Local`). Channels calling a private
   contact add nothing to a plan; the run says how many there were.
9. **Native keys** are the frequency pair plus the place, such as
   `448575000-443575000@VT/Burke`, so a re-export with renamed channels still updates the same
   record. Renaming a zone changes the key: the old record is retired and a new one created.
10. **Parameters**:
    - the file;
    - `network`, the talkgroups' network, default `BrandMeister`;
    - `skipZones`, a comma list, empty by default.
11. **Source settings are forms rendered from the plugin's descriptor.**
    - `plugin/parameterFields.kte` renders any plugin's parameters by type: text, number,
      yes/no, choice, position or distance.
    - `ParameterForm` reads the fields back into parameter text (ADR-0018).
    - The new-source form shows the chosen kind's settings, swapped when the kind changes.
      The source page has a Settings card.
    - The API takes `params` when a source is created, and `PUT /api/sources/{id}/params` to
      change them.
    - Values are checked with the same rules as before (ADR-0018). Errors are reported by
      `params.<key>`, and empty values are not stored, so the default applies.

## Consequences

- The owner uploads what CPEditor saves; no conversion step.
- A repeater from a codeplug starts without a callsign or position. Pool editing (1e) and the
  feeds (M3) fill them in.
- Settings forms now exist for every plugin with parameters; recipes (1g) can reuse the same
  template for transform and target parameters.
- One simplex channel per frequency and mode, as the pool keeps them: two channels on one
  frequency with different tones become one, with a warning.

## Alternatives considered

- **A conversion script to the CSV format.** Rejected by the owner: plugins read native
  formats.
- **Two plugins, one per form.** Rejected: the forms carry the same codeplug, and one plugin
  guarantees one reading of it.
- **Group by frequency pair only.** Rejected after a dry run on the owner's codeplug merged
  two repeaters 80 miles apart on 145.18 MHz.
- **Group by pair and color code.** Rejected: a test zone with a wrong color code would become
  a second repeater instead of a warning, which the owner did not want.
