# ADR-0049: Pattern-based renames in the Zones and Channels transforms

- Status: accepted (2026-12-18)
- Date: 2026-12-18

## Context

Issue #77. A large recipe has hundreds of zones and thousands of channels. The Zones and
Channels (`transform-names`) transforms name them from templates, and Channels can
abbreviate whole words. Anything else means renaming rows one at a time in the codeplug
editor (ADR-0045). Those edits are kept per channel id, so they don't reach channels that
the pool adds later. The owner wants pattern matching and replacing as part of the pipeline.

The owner's choices (2026-12-18):

- rules are **regular expressions**, not wildcards;
- channel rules can be limited **by zone** and **by mode**, and otherwise apply to every
  channel;
- zones that a rule gives the same name **stay separate** and are not merged;
- **no new transformer**: zone rules belong to the Zones transformer and channel rules to
  the Channels transformer.

## Decision

1. **Two new parameters, no new plugin.**
    - Zones (`transform-zones`, 1.1.0) gets `rules`, labelled "Zone rules".
    - Channels (`transform-names`, 1.1.0) gets `rules`, labelled "Channel rules".

   Both are empty by default, so existing recipes give the same codeplug as before.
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
3. **Limits on a channel rule.** Since Channels is normally in the chain once, the limits go
   in the rule's own line, before `::`, as
   `[DMR | FM] [zone pattern] :: pattern => replacement`:
    - `FM :: Parrot => Prt` renames FM channels only;
    - `^VT :: Mount => Mt` renames channels in zones whose names match `^VT`;
    - `DMR ^(NH|VT) :: (?i)local => Lcl` applies both limits.

   A first word of `DMR` or `FM` (any case) is the mode, and the rest before `::` is the
   zone pattern. To filter on zones whose names start with FM, write `(?:FM)`.

   A channel in several zones matches if any of its zones does. A channel in no zone never
   matches a zone pattern. The zone names are those the channel's zones have when Channels
   runs, so after the Zones transformer's own rules in the usual order (Zones, then
   Channels). Zone rules take no limits.
4. **Where the rules apply.**
    - **Zones:** after grouping, to each zone's name: site, city, region, network, band, one
      zone, the simplex zone and `Other`. A zone keeps the id of its name before the rules,
      so the editor's zone layout, zone settings (ADR-0047) and the placement of new
      channels (ADR-0045, 10c) still find it.

      Zones renamed to the same name stay separate. The device fit already makes zone names
      unique (ADR-0029, ADR-0043), and Zones reports the clash.
    - **Channels:** to every channel in the IR, after the template and the abbreviations and
      before the name is shortened to the radio. That means repeater channels, whose names
      come from the templates, and simplex channels, whose names come from the pool and
      which Channels didn't touch before. Channels added in the editor join after the
      transforms, so rules don't reach them.
5. **Checked when saved.** Two plugin API additions, used by both transformers and open to
   any plugin:
    - `ParameterType.Text` gets `lines: Int = 1`. Above 1, the form renders a `<textarea>`
      of that height, the value keeps its line breaks, and `\r\n` is read as `\n`.
      `/api/plugins` shows `lines`.
    - `Plugin.check(params: ParameterValues): Map<String, String>`, empty by default, is
      called by `PluginService` after the specs' own checks pass. It returns messages by
      parameter key, and they are shown by their fields like any other error (ADR-0018).

   These are refused, naming the line:
    - a line without `=>`;
    - a pattern or zone pattern that doesn't compile;
    - a replacement that refers to a group the pattern doesn't have.

   Each rules field holds at most 4,000 characters.
6. **Reported at each transformer's own stage**, with one entry per rule, not one per name:
    - `RENAME_RULE` (info), such as "rule 2 renamed 340 channels";
    - `RENAME_UNUSED` (warning) for a rule that matched nothing;
    - `RENAME_EMPTY` (warning) for each name a rule would leave empty;
    - `RENAME_ZONE_CLASH` (info, Zones only) for each zone name that more than one zone
      ends up with.
7. **Summary.** The transformer's row on the Transforms tab (ADR-0048, 13c) counts the
   field's lines, such as "Zone rules: 3 lines", comments included, as it does for any block
   of lines. It doesn't show the rules themselves.

## Consequences

- The changes the issue asks for take a line or two each, and keep working as the pool
  changes. The chain keeps its four transformers.
- The Codeplug beside the chain already reloads when a transformer is saved, so a rule's
  effect shows there at once, and the report says which rules did nothing.
- Channel names from the Channels rules are shortened to the radio, as template names are.
- Hand renames in the editor still win, because edits are replayed after the transforms. A
  zone layout edited by hand (ADR-0045, 10c) carries its own zone names, so zone rules don't
  reach a layout edited after them. This is how every transform behaves today.
- Channels now renames simplex channels when a rule matches them. Without rules, it leaves
  them as before.
- Plugins can now take multi-line text and run checks across their parameters.
- A pattern with catastrophic backtracking could be slow. Names are short (tens of
  characters) and a recipe is edited only by its owner, so we accept this without a timeout.
  A shared recipe's viewer runs the owner's rules on their own pool, and the same holds.

## Alternatives considered

- **A Rename transformer of its own**, with its limits as parameters and more than one in
  the chain for different limits. The owner preferred the rules inside Zones and Channels.
- **Separate DMR and FM rule fields in Channels**, mirroring its two templates: no mode
  syntax, but a rule for both modes would be written twice, and zone limits would still need
  a syntax.
- **Wildcards** (`*`) with whole-word matching: easier to read, but they can't reorder the
  parts of a name. The owner chose regular expressions.
- **Zone rules applied before grouping**, so zones renamed alike merge: useful for combining
  zones, but the merged zone needs a new id, and zone edits on the old zones would then be
  reported unused. The owner chose to keep them separate.
- **Rules in the codeplug editor** (a find and replace over the grid): such edits would be
  kept per channel, which is the problem the issue describes.
