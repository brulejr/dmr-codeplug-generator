# ADR-0043: Repeated channel names in CPS targets

- Status: accepted (2026-12-15); for channel names, superseded by ADR-0052 once that is accepted
- Date: 2026-12-15

## Context

The Names transform names DMR channels `{tg}` by default (ADR-0029), so every site's Parrot
channel is `Parrot`. The Zones transform puts each site in its own zone, so on the radio the
zone tells the copies apart. The GD-168 through qdmr shows exactly that, since qdmr refers
to channels by id.

The DM-32UV CPS, GD-168 CPS and CPEditor (DB25-D) targets made every channel name unique
across the codeplug with `NameFit.unique` (ADR-0030, ADR-0033, ADR-0034), so the copies
became `Parrot~2` to `Parrot~55`: a suffix that takes room and says nothing (issue #50).

The formats differ in what they actually need:

- The DM-32UV CPS `zones.csv` and the AnyTone CPS `Zone.CSV` list a zone's members by
  channel name, so channel names must be unique across the codeplug.
- CPEditor keeps channels inside zones, and scan lists name a channel by zone and channel
  name. A channel name need only be unique in each zone that holds it.

## Decision

At the owner's choice (2026-12-15), `NameFit.unique` takes optional tags and scopes, both
per name:

1. **Tags (DM-32UV CPS, GD-168 CPS).** A channel's tag is its first zone's name. The first
   channel with a name keeps it as it is. A later one that clashes takes its tag:
   `Parrot NH BrkMtn`. The name keeps up to the length less 7 characters (a space and at
   least 6 for the tag), and the tag is shortened by the usual `NameFit` rules to fill the
   rest. A tag is used only where it tells names apart: the same name with the same tag
   again (two channels in one zone) ends in a number instead.
2. **Scopes (DB25-D).** A channel's scopes are the zones that hold it, and a name clashes
   only with names sharing one of them. Every site's Parrot stays `Parrot`.
3. **Numbers stay the last resort.** A name still clashing, without a tag, or in a length
   too short for a tag (under 10) ends in `~2`, `~3`, ... as before, shortened from the
   tagged name where there is one.

Zones, scan lists, RX group lists and talkgroups keep codeplug-wide uniqueness with numbers.
Each changed name is still reported as `CPS_NAME` or `CPE_NAME`.

## Consequences

- Repeated channel names show the site on the DM-32UV and GD-168 CPS, and stay plain on the
  DB25-D.
- A tag eats room: a long talkgroup name loses letters to it. Recipes can still name
  channels `{city} {tg}` or similar and avoid clashes altogether.
- The tag comes from the target's zones, so it follows whatever zoning the recipe chose; a
  channel in no zone has no tag and gets a number.

## Alternatives considered

- **Tag every copy of a repeated name**, the first included: consistent, but every Parrot
  loses letters, including the one that needs none.
- **A number without the tilde** (`Parrot 2`): shorter, but still says nothing about the site.
- **Write duplicate names on the DM-32UV**: its CPS matches zone members by name, so a
  duplicate would at best point every zone at the first channel of that name.
- **Disambiguate in the Names transform**, before the targets: the transform does not know
  which formats need unique names, and the qdmr output, which needs none, would change too.
