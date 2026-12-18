# ADR-0049: Pattern-based renames of zones and channels

- Status: proposed
- Date: 2026-12-18

## Context

Issue #77. A large recipe has hundreds of zones and thousands of channels. The Zones and
Channels (`transform-names`) steps name them from templates, and Channels can abbreviate
whole words. Anything else means renaming rows one at a time in the codeplug editor
(ADR-0045). Those edits are kept per channel id, so they don't reach channels that the pool
adds later. The owner wants pattern matching and replacing as part of the pipeline.

The owner's choices (2026-12-18):

- rules are **regular expressions**, not wildcards;
- channel rules can be limited **by zone** and **by mode**, and otherwise apply to every
  channel;
- zones that a rename gives the same name **stay separate** and are not merged.

## Decision

1. **A Rename transform.** `transform-rename` in `transform-core` ("Rename"), a step of the
   chain like the others (ADR-0029), with these parameters:
    - `zoneRules`: zone rules, one per line;
    - `channelRules`: channel rules, one per line;
    - `inZones`: an optional pattern; when it is set, the channel rules apply only to
      channels in a zone whose name matches it;
    - `mode`: `any` (the default), `dmr` or `fm`; the channel rules apply only to channels
      of that mode.

   A recipe can have more than one Rename step, each with its own filters. That covers
   rules that need different filters without a grammar for filters inside each rule.
2. **Rule lines.** Each line is `pattern => replacement`, split at the first `=>`:
    - both sides are trimmed; to match a space at either end, use `\s` or `\x20`;
    - the pattern is a Java regular expression, and every match in the name is replaced;
    - the replacement uses Java's syntax (`$1`, `${name}`, `\$` for a dollar sign), and may
      be empty to delete what matched;
    - `(?i)` at the start of a pattern makes the rule ignore case;
    - blank lines and lines starting with `#` are skipped;
    - rules run in order, each on the result of the rule before;
    - after the rules, runs of spaces collapse to one and the name is trimmed, as
      Abbreviations does.

   A name that the rules leave empty is kept as it was, with a warning.
3. **What a rule changes, and what it keeps.**
    - Zone rules rename `Zone.name`, and the zone keeps its id. The editor's zone layout,
      zone settings (ADR-0047) and the placement of new channels (ADR-0045, 10c) all go by
      zone id, so they still find the zone.
    - Zones renamed to the same name stay separate. The device fit already makes zone names
      unique (ADR-0029, ADR-0043), and the step reports the clash (`RENAME_ZONE_CLASH`).
    - Channel rules rename `Channel.name` and nothing else. Every channel in the IR is
      renamed: repeater and simplex channels from the pool. Channels added in the editor
      join after the transforms, so rules don't reach them.
    - `inZones` matches a zone's name as the step received it, before this step's zone
      rules. That way a step's zone rules and channel rules don't depend on each other. A
      channel in several zones is renamed if any of its zones matches. A channel in no zone
      never matches a set `inZones`.
4. **Where it runs.** When a Rename step is added, it goes after the last Zones or Channels
   step, or at the end of the chain if there is neither. That puts it before Scan lists,
   which names its lists after the zones, and before Order, which can sort by name. The
   step can be moved like any other. New recipes don't start with one.
5. **Checked when saved.** Two plugin API additions, used by Rename and open to any plugin:
    - `ParameterType.Text` gets `lines: Int = 1`. Above 1, the form renders a `<textarea>`
      of that height, the value keeps its line breaks, and `\r\n` is read as `\n`.
      `/api/plugins` shows `lines`.
    - `Plugin.check(params: ParameterValues): Map<String, String>`, empty by default, is
      called by `PluginService` after the specs' own checks pass. It returns messages by
      parameter key, and they are shown by their fields like any other error (ADR-0018).

   Rename refuses these, naming the line:
    - a line without `=>`;
    - a pattern that doesn't compile;
    - a replacement that refers to a group the pattern doesn't have;
    - an `inZones` that doesn't compile.

   Each rules field holds at most 4,000 characters.
6. **Reported at stage `transform:transform-rename`.** One entry per rule, not one per
   name:
    - `RENAME_RULE` (info), such as "rule 2 renamed 340 channels";
    - `RENAME_UNUSED` (warning) for a rule that matched nothing;
    - `RENAME_EMPTY` (warning) for each name a rule would leave empty;
    - `RENAME_ZONE_CLASH` (info) for each zone name that more than one zone ends up with.
7. **Summary.** The step's row on the Transforms tab (ADR-0048, 13c) counts its rules and
   names its filters, such as "3 zone rules, 2 channel rules, FM, in zones ^VT". It doesn't
   show the rules themselves.

## Consequences

- The changes the issue asks for take a line or two each, and keep working as the pool
  changes.
- The Codeplug beside the chain already reloads when a step is saved, so a rule's effect
  shows there at once, and the report says which rules did nothing.
- Hand renames in the editor still win, because edits are replayed after the transforms. A
  zone layout edited by hand (ADR-0045, 10c) carries its own zone names, so zone rules don't
  reach a layout edited after them. This is how every transform behaves today.
- Plugins can now take multi-line text and run checks across their parameters.
- A pattern with catastrophic backtracking could be slow. Names are short (tens of
  characters) and a recipe is edited only by its owner, so we accept this without a timeout.
  A shared recipe's viewer runs the owner's rules on their own pool, and the same holds.

## Alternatives considered

- **Wildcards** (`*`) with whole-word matching: easier to read, but they can't reorder the
  parts of a name. The owner chose regular expressions.
- **Filters inside each rule** (`pattern => replacement ; zone=^VT ; mode=FM`): one step
  covers everything, but at the cost of a small grammar to learn and check. More than one
  Rename step does the same with the existing form.
- **Merging zones with the same name**: useful for combining zones, but the merged zone needs
  a new id, and zone edits on the old zones would then be reported unused. The owner chose to
  keep them separate.
- **Rules in the codeplug editor** (a find and replace over the grid): such edits would be
  kept per channel, which is the problem the issue describes.
- **Extending Abbreviations in Channels**: Abbreviations covers only repeater channels and
  whole words, and doesn't rename zones.
