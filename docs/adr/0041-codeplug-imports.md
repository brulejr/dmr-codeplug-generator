# ADR-0041: Codeplug imports

- Status: accepted (2026-12-13)
- Date: 2026-12-13

## Context

The owner chose the backlog's codeplug imports as M8: qdmr YAML, the AnyTone CPS CSV export
and CHIRP CSV, each as a source plugin that reads the native format (as the CPEditor import
does, ADR-0021), not through a conversion script.

A codeplug is laid out for a radio: one channel per talkgroup, zones that repeat channels,
and no callsigns, positions or networks. ADR-0021 decided how the CPEditor import turns such
channels into repeaters, simplex channels and talkgroup plans. qdmr and AnyTone codeplugs
have the same shape (channels, zones, contacts, RX group lists); CHIRP's has channels only.
The project already writes qdmr YAML (`target-qdmr`) and the AnyTone CSV set
(`target-anytone-cps`), so it knows both layouts.

## Decision

- **One way to read channels.** ADR-0021's channel model and grouping move from
  `source-cpeditor-import` into the plugin API, package `io.brulejr.pluginapi.codeplug`:
  repeaters are frequency pairs split by the place a zone names, the mode follows the
  channels, the most common value wins where channels disagree (with a warning), DMR
  repeaters are named from town, band and mode, callsigns come from channel names, plans
  come from group-call channels on their receive timeslot, and native keys are the frequency
  pair plus the place. Each import only reads its format into that channel model. The
  CPEditor import keeps its behaviour, which its existing tests show.
- **Same settings everywhere.** Every codeplug import takes the uploaded file, `network`
  (default `BrandMeister`) and `skipZones`, as the CPEditor import does. CHIRP, which has no
  zones and no DMR, takes only the file.
- **Private sources.** Like every import, each is an owner-private source: the file is kept,
  re-runs update the same records, and the owner can share it (ADR-0038).
- **qdmr YAML (`source-qdmr-import`)**, read with SnakeYAML: `channels` (digital and analog,
  with their contact, group list, timeslot, color code and tones), `zones`, `contacts`
  (digital contacts give talkgroup numbers and call types) and `groupLists`. qdmr's
  references between them (`id`s) are resolved; an unknown reference is a warning.
- **AnyTone CPS CSV (`source-anytone-import`)**, read with Commons CSV from a ZIP of the
  export folder: `Channel.CSV` (required), `Zone.CSV`, `TalkGroups.CSV` and
  `ReceiveGroupCallList.CSV`, columns found by header name so the GD-168 layout (ADR-0033)
  and close variants read; other files in the ZIP are ignored. A ZIP is used because the CPS
  exports a folder of files and an upload is one file.
- **CHIRP CSV (`source-chirp-import`)**, analog only: `Duplex` `+` or `-` with `Offset`, or
  `split` with `Offset` as the transmit frequency, gives a repeater, blank gives a simplex
  channel; `Tone`, `TSQL`, `DTCS` and `Cross` set the tones; `FM` and `NFM` are read, other
  modes are skipped with a warning. Without zones there are no places, so repeaters are named
  from the channel name.
- **Read back what we write.** Each import with a matching target is tested by importing
  that target's output for a made-up codeplug and comparing repeaters and talkgroups.

## Amendment for step 8b (accepted 2026-12-14)

Building the imports settled details the decision above left open, or got wrong:

- **RX group lists are not read**, by the qdmr import (8a) or the AnyTone one. A repeater's
  talkgroup plan comes from its channels' contacts and timeslots (ADR-0021). An RX group
  list holds the talkgroups a radio listens to on a channel, and codeplugs often share one
  list across many repeaters, so reading it would give every such repeater talkgroups it
  does not carry. qdmr's `groupLists` and AnyTone's `ReceiveGroupCallList.CSV` are ignored
  like the other files.
- **AnyTone mixed channels** (`A+D TX A`, `D+A TX D`) are read by the mode they transmit in,
  with one warning that counts them.
- **AnyTone text** is UTF-8 when it is valid UTF-8, and otherwise Windows-1252, which the
  Windows CPS writes. Files are found by name anywhere in the ZIP, so a zipped folder and
  zipped files both work. Only `Channel.CSV`, `Zone.CSV` and `TalkGroups.CSV` are unpacked,
  at most `dmr.plugins.source-anytone-import.max-unpacked-bytes` (20 MB) in all, against ZIP
  bombs. The app's 5 MB upload limit stays: a GD-168 export with a 16 MB
  `DigitalContactList.CSV` zips to about 3.4 MB, and the form's help says that file can be
  left out of the ZIP anyway.
- **A contact not in `TalkGroups.CSV`** has no number, so its channels add nothing to a plan;
  one warning names such contacts.

## Consequences

- Fixes and improvements to channel grouping reach every codeplug import at once.
- The plugin API grows a package; plugins still depend only on the API.
- A codeplug's zones are not imported as zones: recipes build zones (ADR-0029).

## Alternatives considered

- **Copying the grouping into each plugin.** Quicker for the first import, but the readings
  of one codeplug in two formats could drift apart.
- **One import plugin for every format, chosen by content.** One settings form, but the
  formats share little beyond the grouping, and a plugin per format can be switched off
  alone (ADR-0037).
- **Importing zones as recipe zones.** Recipes would need a fixed-zone transform, which is a
  separate design.
