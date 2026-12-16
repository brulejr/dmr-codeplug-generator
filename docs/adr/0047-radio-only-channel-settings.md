# ADR-0047: Radio-only channel settings

- Status: accepted (2026-12-15)
- Date: 2026-12-15

## Context

Every target writes some channel fields the common IR doesn't have, each with a fixed value:
the DM-32UV's TX Admit, Forbid TX and Squelch Level; AnyTone's Busy Lock/TX Permit and PTT
Prohibit; CPEditor's TX Policy and Rx only; qdmr's `admit` and `rxOnly`. A radio's power
levels are also its own (the DM-32UV has Low, Middle and High), and the writers map the
common five onto them. ADR-0045 (decision 6) reserved a radio layer's `settings` for these.

The owner's choices (2026-12-15):

- four settings in the first pass: **power in the radio's own levels**, **RX only**, **TX
  admit** (busy lock) and **squelch level**;
- set at three levels: **the radio, a zone, a channel**, the narrower winning;
- radio-wide options stay where they are, as each target's settings on the recipe page
  (ADR-0030). This milestone is channel settings only, in the editor's radio tabs.

## Decision

1. **Targets declare them.** `TargetPlugin.channelSettings(profile): List<ParameterSpec>`,
   empty by default, in the same terms as plugin parameters (ADR-0018): a key, a label, a
   type (choices, integers, yes/no) and a default. The default is what the writer writes
   today, so a codeplug without settings is written as before, byte for byte. Keys are shared
   where the meaning is (`power`, `rxOnly`, `txAdmit`, `squelch`); a target offers only those
   its radio has, with its own options (the DM-32UV's `power` is `low`, `middle`, `high`).
   A `power` setting with no value keeps the mapping from the common power.
2. **The writer reads them.** `TargetContext.channelSettings(channelId): ParameterValues`,
   empty by default, gives a channel's values with the levels resolved: the channel's, else
   its zone's, else the radio's, else the setting's default. A channel in several zones takes
   its first zone's. `prepare` and the preview don't need them; the run's codeplug (ADR-0046)
   and the radio views show them in a column of their own.
3. **Stored in the radio layer** (ADR-0045): `settings` (channel id to values, as reserved),
   `zoneSettings` (zone id, the fitted one, to values) and `radioSettings` (values). Values
   are text, checked against the target's specs when saved; an unknown key or a bad value is
   refused by name. The common layer has none. A value whose key the target no longer
   declares, or whose channel or zone is gone, is kept and reported `EDIT_UNUSED`, as other
   edits are.
4. **Applied at stage `edit:<plugin>/<profile>`**, with one report entry per setting and
   level (`SETTING`, e.g. "rxOnly on for 12 channels of zone NOAA"), not one per channel.
5. **Editor.** In a radio's tab:
    - a **Radio settings** section, folded, with the target's settings as a form; a blank
      field shows the default as its placeholder;
    - in the Zones panel, each zone's settings in a row that unfolds, blank meaning the
      radio's;
    - in the grid, a **Settings** column with the channel's own values marked and the
      inherited ones plain, and an editor that unfolds under the row.
      Each saves on change and is marked and undone like any other edit (ADR-0045, 10c).
6. **API.** Under `/api/recipes/{id}/codeplug/edits?layer=<plugin>/<profile>`:
   `GET .../settings/spec` lists the target's settings; `PUT .../settings/radio`,
   `PUT .../settings/zones/{zoneId}` and `PUT .../settings/channels/{channelId}` set values
   (a null clears one); the layer's `GET` returns them. Bruno requests for each.

## Consequences

- A listen-only zone, a channel that must wait for a free channel, or a radio's real power
  levels are set once and survive pool refreshes, like every other edit.
- Each target maps the shared keys to its own columns, so a new target opts in setting by
  setting. The options a CPS accepts must be checked against it by hand, once per target.
- Unset settings change nothing in the files, which the existing golden tests guard.

## Alternatives considered

- **Settings on the common layer:** the options differ by radio (power levels above all),
  and a value one radio has no meaning for would be silently dropped by the others.
- **Per channel only,** as reserved: a 40-channel weather zone would need 40 edits.
- **Every column each CPS has:** dozens per radio, most never changed; the four chosen
  come first, and a target can add more keys later without a new design.

## Amendment for step 12a (proposed)

As built:

- **Resolved during the fit.** `CodeplugBuilder.fit` asks the target for its settings and
  resolves the layer's values over the codeplug fitted a second time: the zone a value is
  set for is that fitted codeplug's zone, as the radio views list it. The result rides on
  `FittedCodeplug.settings`; the generation's `TargetContext.channelSettings` reads from it.
  `prepare` and the previews don't use it yet (12b shows it).
- **Stored canonical, cleared by null.** A saved value is the checked value in its plain form
  (`true`/`false`, a number without leading zeros, a choice's value); a null value removes
  the key, and a level left with no keys is removed. A blank value is refused: send null.
- **Unused values** are reported `EDIT_UNUSED` at generation, with the key, zone id or channel
  id as subject: a key the radio no longer offers, a value that no longer passes its check,
  or a zone or channel the fitted codeplug lacks. They are kept in the layer. The layer's
  `unused` list (ADR-0045) counts a channel's settings like its other edits.
- **`SETTING` entries**, one per setting, level and value: "RX only: on for 12 channels of
  zone NOAA", "Squelch level: 5 for 30 channels" (the radio's), "Power: Middle for 1
  channel, set per channel". A default is not reported.
- **The common layer** lists no settings (`GET .../settings/spec` gives an empty list), and
  setting one there is refused, naming `layer`.
- **DM-32UV CPS values.** `power` writes Low, Middle or High; unset, the common power is
  mapped as before, and a channel with `power` set is not reported `POWER_MAPPED`.
  `rxOnly` writes Forbid TX 1. `squelch` is 0 to 9, default 3. `txAdmit` offers Always,
  Channel free and Color code free, unset meaning Always: written "Always" (DMR) or "Allow
  TX" (FM) as before, "Channel Free", and "Color Code Free" for DMR (an FM channel takes
  "Channel Free"). Only "Always" and "Allow TX" are seen in the CPS's export; the other two
  spellings are unconfirmed until the CPS import check. (Step 12b gave `txAdmit` the default
  Always, which writes what unset did, so the editor can say what a blank inherits.)

## Amendment for step 12b (proposed)

As built:

- **One form for every level.** The radio's section, each zone's settings and a channel's
  each show the target's settings as one control apiece: a menu for yes/no and choices
  (its first option "Inherit (value)", or "Not set" where nothing would be written, as for
  Power), a number field for integers (the inherited value as its placeholder). An own
  value is highlighted with an undo that clears it; a refusal shows on its control. A
  viewer of a shared recipe sees the values, own ones marked, without controls.
- **What a change sends back.** A radio or zone change sends back the Zones body with the
  grid's first page, the radio's section and the section headers out of band, as every
  inherited value may follow; the changed zone's settings stay open. A channel change
  sends back its row, its settings open.
- **The grid's Settings column** sums up each channel's values as they apply (resolved over
  the radio's fitted codeplug), its own as marked badges and inherited ones plain; the
  editor unfolds under that summary.
- **"Undo channel edits"** clears the channels' own settings too; the zones' and the radio's
  stay. Reset clears them all.
- **Views.** A radio's preview and a run's `codeplug.json` give each channel `settings`, its
  effective values by label as people read them ("RX only": "on"); the common and raw
  views give null. The Codeplug tables add a Settings column when a channel has them,
  and, first, a **Radio settings** line (on a run's page and in the recipe card's radio
  views) listing the report's `SETTING` entries ("RX only: on for 4 channels"), its
  header saying how many are set, or "defaults" with the values every channel has.
- **The common tab** has no settings section or column, and its settings requests are 404s.
- **A fifth DM-32UV setting, at the owner's request (2026-12-16):** `talkaround`, Talk around,
  yes/no, default on; off writes the channel's Forbid Talkaround 1. The owner also asked for
  analog and digital mic gain and the TX timer; the CPS's CSV import has no column for them
  (they are radio-wide general settings), so they wait for the qdmr target (12c), whose
  YAML carries the radio's mic level and timeout.

## Amendment for step 12c (proposed)

As built. The qdmr values were checked with dmrconf 0.15.0: each written, encoded for the
DM-32UV and the AT-D168UV, and, for the DM-32UV, decoded back.

- **qdmr** (every profile):
    - `power` offers the radio's levels: the DM-32UV's Low, Mid and High (dmrconf folds Min
      and Max into them), the GD-168's Low and High, qdmr's five for the others. Unset, the
      channel's power is mapped as before.
    - `rxOnly` writes `rxOnly`.
    - `txAdmit` writes `admit`. qdmr takes Always, Free or ColorCode on DMR channels, and
      Always, Free or Tone on FM ones. Channel free is Free, and color code free on an FM
      channel is Free too. Unset, it writes ColorCode on DMR and Always on FM, as before.
    - `squelch` (0 to 10) is written on FM channels only, the only ones qdmr gives one; the
      DM-32UV rounds it (5 reads back as 4). Unset, nothing is written.
    - qdmr writes no talk around: its `extended: talkaround` reads differently from the
      CPS's Forbid Talkaround.
- **qdmr's radio-wide settings** sit on the recipe page, as target settings (ADR-0030), not
  per channel: Mic gain (1 to 10), FM mic gain (1 to 10) and TX timer (0 to 500 s, 0 off).
  These were the owner's DM-32UV mic gains and TX timer, which the CPS's CSV cannot carry.
    - A mic gain writes qdmr 0.15's `audio` block (`micGain`, `fmMicGain`) in place of
      `micLevel`, since only that block has the FM gain apart.
    - The TX timer writes `tot`; the DM-32UV caps it at 500 s.
    - Unset, the file is as before (`micLevel: 3`, no `tot`). dmrconf scales mic gain to
      the radio's own steps: on the DM-32UV, 3 reads back as 1 and 7 as 5.
- **AnyTone CPS:**
    - `power` offers Low, Middle, High and Turbo.
    - `rxOnly` writes PTT Prohibit On.
    - `txAdmit` (default Always) writes Busy Lock/TX Permit:
        - always: "Always" on DMR and "Off" on FM, as before;
        - channel free: "Channel Free" on DMR and "Busy" on FM;
        - color code free: "Same Color Code" on DMR, and "Busy" on FM.

      Only "Always" and "Off" appear in an export so far; the other spellings are
      unconfirmed until a CPS import.
- **CPEditor (DB25-D):** `power` (Low, High) writes Tx Power; `rxOnly` writes Rx only ON. TX
  Policy waits: only IMPOLITE appears in a CPEditor file, and a wrong value could stop
  CPEditor reading the codeplug.
- Each writer leaves a channel whose `power` is set out of its `POWER_MAPPED` entries.

