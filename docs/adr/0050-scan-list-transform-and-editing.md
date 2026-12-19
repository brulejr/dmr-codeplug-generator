# ADR-0050: Scan lists filtered, grouped, renamed and edited like zones

- Status: proposed
- Date: 2026-12-18

## Context

Issue #78 asks for a way to filter, transform and edit scan lists that matches how zones and
channels are handled.

Today the Scan lists transform (`transform-scan-lists` 1.0.0, ADR-0029) has one choice. It
either gives each zone a scan list of all its channels, named after the zone, or removes scan
lists. The codeplug editor (ADR-0045) can set one channel's scan list by name in the grid. It
has nothing like the Zones panel for the lists themselves. On a large recipe this means:

- every zone gets a list;
- every channel in a zone is scanned, Parrot and TAC channels included;
- a list's name can differ from its zone's only through a hand edit of every channel in it.

Zones and channels can now be renamed by pattern (ADR-0049). Zones can also be laid out by
hand, in the common layer and per radio (ADR-0045, amendments for 10c and 10e).

The owner chose all four transform additions offered (rename rules, a zone filter, a channel
filter and more groupings), a Scan lists panel in the editor like the Zones panel, and two
steps.

## Decision

### Step 15a: the Scan lists transform (1.1.0)

1. **Groupings.** The `mode` parameter keeps its key and its two values, and gains three:
    - `perZone` (default): one list per zone, named after it, as today.
    - `network`: one list per network, named as the Zones transform names network zones
      (the repeater's network, `FM` for an FM repeater, `Other` without one).
    - `band`: one list per band, named as the Zones transform's band zones.
    - With either, simplex channels go in a list `Simplex`, as they go in the Simplex zone.
    - `one`: one list of every scanned channel, named `All`.
    - `none`: no scan lists, as today.

   Lists follow the order of their first channel. A list's id comes from the name it is
   grouped under (`StableIds.scanList`), as today.

2. **Filters.** Each one decides which channels are scanned. A channel that isn't scanned
   is in no list and has no scan list. All filters must pass:
    - **Modes** (`modes`): all (default), DMR only or FM only.
    - **Zones** (`zones`): a regular expression. Only channels in a zone whose name it finds
      are scanned. With `perZone`, only those zones get a list.
    - **Only channels** (`include`): a regular expression. Only channels whose name it finds
      are scanned.
    - **Leave out channels** (`exclude`): a regular expression. Channels whose name it finds
      are not scanned, for example `(?i)parrot|tac`.

   Patterns are found anywhere in the name (`Regex.containsMatchIn`, as rules match). They
   take `(?i)` and are checked when the step is saved, through `Plugin.check`. Names are as
   the transforms before this step left them, so Scan lists runs after Zones and Channels.
   That is the default chain's order, and the step's help says so.

3. **Scan list rules** (`rules`) use the zone rules' syntax and code (`RenameRules`, ADR-0049),
   without limits. They run on each list's name after grouping. A renamed list keeps its id,
   so the editor's scan list edits still find it. Lists renamed alike stay separate, reported
   as `RENAME_SCAN_LIST_CLASH`, and the device fit makes their names unique.
   `RENAME_RULE`, `RENAME_UNUSED` and `RENAME_EMPTY` are reported with the noun "scan list".

4. **Each channel scans the first list that holds it**, as today.

5. **Reports.** `SCAN_LIST_FILTERED` (INFO) gives how many channels the filters left out. A
   warning, `SCAN_LIST_NONE`, says when the filters left no channel to scan.

6. **Without the new parameters the output is unchanged**, checked by the existing goldens.

### Step 15b: the editor's Scan lists panel

7. **The layout is stored whole**, as zones are (amendment for 10c): `scanLists`, each with
   id, name and channel ids in order. It is absent until the first change, which starts from
   the codeplug as the transforms and the earlier edits leave it. Each layer has its own
   layout, the common one and each radio's (amendment for 10e).

8. **The grid's Scan list cell edits the layout once there is one.** Starting a layout folds
   the channels' scan list field edits into it, and clears those field edits. After that, the
   cell is a menu of the layout's lists, with "none" and "a new list". It moves the channel
   out of the list the filter shows (or out of its first list) into the one chosen, as the
   zone menu does. Without a layout, the cell edits the field as today.

9. **Applying a layout**, after the field edits, the hidden channels and the zone layout:
    - Lists follow the layout's order, and channels each list's order.
    - A channel the layout doesn't place, new to the pool, joins the laid-out list with its
      transformed list's id. If there is no such list, it is scanned in no list. Unlike a
      new channel's zone, there is no `New` list, since scanning unrelated channels together
      isn't useful. Either case is reported as `EDIT_NEW_CHANNEL`.
    - A channel gone from the codeplug leaves the layout silently. A hidden channel keeps
      its place.
    - A laid-out list left empty stays in the layout but is left out of the codeplug,
      reported as `EDIT_EMPTIED`. This is unlike zones, because an empty scan list does
      nothing in a radio.
    - `EDIT_SCAN_LISTS` notes that the layout was applied.

10. **Rules.**
    - Names are trimmed, required, at most 32 characters and unique ignoring case.
    - Ids are required and unique.
    - There are at most 1,000 lists. This is a guard only, since radios hold 250 at most.
    - A radio layer's layout is also checked against the radio's profile when saved:
      the number of lists, the channels in a list, and name lengths. A profile without scan
      lists, such as `radiofoundry`, has no panel and refuses a layout.
    - A channel may be in several lists. A move takes it out of the one it is moved from only.

11. **Editor.**
    - A Scan lists panel sits below the Zones panel. It renames lists (on change), moves them
      up and down, removes them, adds a list, and undoes the layout.
    - A scan list filter beside the zone filter shows one list's channels. Up and down then
      reorder them within the list.
    - Changes send back the panel and the grid together, with a refusal shown on the panel.
    - A shared recipe's viewer sees the panel read-only.

12. **API**: `PUT` and `DELETE /api/recipes/{id}/codeplug/edits/scan-lists?layer=`, as for
    zones, with Bruno requests.

## Consequences

- A large recipe's scan lists can be cut to what's worth scanning, and named apart from
  their zones, without touching each channel.
- These choices follow the zones and channels:
    - the rules' syntax, their report entries and the clash behaviour;
    - the whole-layout edit, layered as zone layouts are.

  The new behaviour has nothing new to learn.
- Filters by name depend on the step order. Scan lists placed before Channels would see
  names that Channels hasn't set yet. The help text says to run it after Zones and Channels.
- Two ways of setting a channel's scan list (the field and the layout) need the folding
  rule in decision 8. A layer uses one or the other, never both.
- An empty laid-out list behaves differently from an empty laid-out zone. The report
  explains it.

## Alternatives considered

- **A separate filter transformer for scan lists.** Rejected, as in ADR-0049: the owner
  wants these in the transformer that makes the lists.
- **Filters as rules with limits** (like channel rules' `DMR ^VT ::`). Rejected: a filter
  says which channels are in, not how a name changes, and four plain fields read better.
- **A `New` list for new channels in an edited layout.** Rejected, see decision 9.
- **Keep the grid's field edits beside the layout.** Rejected: two sources for one
  channel's list would need precedence rules the owner would have to learn.

## Amendment for step 15b (accepted 2026-12-18)

Building the editor's scan list layout settled these details:

- **Stored as `scanLists` and `unscanned`**, as zones are stored as `zones` and `unzoned`.
  `unscanned` lists the channels the layout puts in no list on purpose, so they aren't taken
  for channels new to the pool.
- **The cell moves to a list by name, and a new name makes a new list.** The zone cell is
  different: it refuses a zone that isn't there yet. A scan list's field edit always made a
  list from a new name, and the cell keeps that. With a layout, the API's channel edit with
  `scanList` moves the channel in the layout the same way.
- **A channel added by hand while there is a layout** is placed in it: in the list its
  `scanList` names (a new one when no list has that name), or in no list.
- **The scan list filter shares the grid's filter**, as `scan:<list id>` among the zone
  choices. Every request already carries that filter, so nothing new is needed to keep it.
- **No per-list undo.** The panel undoes the whole layout. It marks lists added by hand, and
  lists that hold no channels, which aren't written.
- **"A radio without scan lists" is a device feature.** `DeviceFeature.SCAN_LISTS` is in the
  default feature set, and the RadioFoundry profile leaves it out. A limit of 0 would have
  been the other way, but device limits must be positive. The fit is unchanged: RadioFoundry's
  writer still drops the lists and reports `SCAN_LISTS_DROPPED`.
