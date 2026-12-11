# ADR-0013: Expansion rules and generation defaults for the first codeplug (M1)

- Status: accepted (2026-12-10)
- Date: 2026-12-10

## Context
Step 1g (numbered 1d before steps were added for the console UI, the CPEditor import and pool editing) builds the first end-to-end codeplug from a minimal recipe. The plan said "one
channel per repeater × static talkgroup, one zone" but left open what happens to other
kinds of records, which defaults apply, and when a generation should refuse to start.

## Decision
Expansion (ADR-0011) follows these rules in M1:

| Candidate | Becomes |
| --- | --- |
| DMR repeater with a talkgroup plan | one digital channel per talkgroup and timeslot in the plan |
| DMR repeater without a plan | nothing; a `WARN` report entry `NO_TALKGROUP_PLAN` |
| FM repeater | one analog channel with its tones |
| MIXED repeater | the analog channel plus the digital channels above |
| FM simplex | one analog channel |
| DMR simplex | one digital channel on TS1, the row's color code, transmitting to TG 99 |

Defaults, made recipe options in M4:
- Power: high.
- Analog bandwidth: wide (25 kHz), as most US FM repeaters are.

Structure:
- RX group lists: one per repeater, holding its plan's talkgroups. Lists with the same
  talkgroups are merged into one.
- Zones: one, named after the recipe. Channels are ordered by name, then receive
  frequency, so the output order is stable. Splitting over-full zones is M4's fit step.

Guards and matching:
- A generation refuses to start when the user's profile lacks a callsign or DMR ID, and
  the page links to the profile.
- Region selection matches trimmed text, ignoring case. Normalizing regions to
  ISO 3166-2 waits for M3, when feeds bring differently spelled regions.

## Consequences
- Every M1 record either becomes channels or produces a report entry.
- The defaults suit the owner's US radios; other users need the M4 recipe options.

## Alternatives considered
- **A DMR repeater without a plan gets one channel with no talkgroup:** a channel that
  cannot transmit usefully, and hides the missing plan.
- **One RX group list per talkgroup or one for the whole codeplug:** the first wastes
  list slots, the second lets every channel hear every talkgroup.
