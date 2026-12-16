# ADR-0045: A codeplug editor with common and per-radio layers

- Status: accepted (2026-12-15)
- Date: 2026-12-15

## Context

The Codeplug card shows a recipe's codeplug raw, common, or as each of its radios gets it
(ADR-0044). What the transforms cannot express can't be changed: renaming one channel,
dropping another, moving a channel to a different zone, or adding a channel the pool
doesn't have. The owner wants a CHIRP-like editor for that: a grid of the codeplug's
channels, changed cell by cell (owner, 2026-12-15).

The owner's choices (2026-12-15):

- edits on both the **common** layer (every radio) and **per radio**;
- in scope: channel fields, zones and order, hiding channels, and adding channels;
- the editor on a **page of its own**;
- edits are **part of the recipe** when it is shared;
- room kept for **radio-only settings** later, which have no common equivalent.

The codeplug is built again from the pool on every preview and generation (ADR-0032), so
edits can't be written into it. They have to be kept apart and replayed, as pool edits are
(ADR-0022). Channel ids are already stable across builds (ADR-0014):
`ch-<repeater>-<talkgroup>-<timeslot>`, `ch-<repeater>-fm`, `sx-<simplex>`. Zone and scan
list ids come from their names.

## Decision

1. **Layers in the pipeline.**

    ```
    select → expand → transforms → common edits → fit → radio edits → fit → prepare → write
    ```

    - Common edits apply to every radio of the recipe and then go through each radio's fit
      and naming (ADR-0029, ADR-0043).
    - A radio's edits apply to that recipe target alone, after its fit, keyed by the
      fitted ids (a split zone's parts are `zone-x-1`, `zone-x-2`, ...). The fit runs again
      after them. A radio's edits stay within its limits, and a pool that grows later
      can't break the radio.
    - The preview's common view and each radio view (ADR-0044) show their layer's edits.
      The raw view shows none.

2. **Storage.** `recipe_codeplug_edit (recipe_id, layer, edits JSONB, updated_at)`, one row
   per recipe and layer. `layer` is `common` or a recipe target's `plugin/profile` value.
   A radio layer is deleted when its target leaves the recipe, and all layers are deleted
   with the recipe. `edits` is a versioned document (`"v": 1`) with:
    - `channels`: per channel id, its edited fields. `null` means cleared, which differs
      from no edit (as in ADR-0022).
    - `hidden`: ids of channels left out of this layer.
    - `added`: channels that exist only in this recipe, with ids `hand-<n>`.
    - `zones`: absent, or the whole zone layout (zones in order, each with its name and
      channel ids in order).

3. **What can be changed.**
    - **Channel fields:** name, power, and scan list (by name; a new name makes a new scan
      list, none removes the channel from its list). On FM channels also bandwidth.
      Frequencies, color codes and tones are the repeater's and stay pool edits (ADR-0022).
      A DMR channel's talkgroup and timeslot are its talkgroup plan's, and part of its id,
      so they stay plan edits. The editor links to the repeater for all of these.
    - **Hidden channels** leave the codeplug, its zones and its scan lists. The repeater
      stays in the pool.
    - **Added channels** carry every field, checked as the pool checks hand-added records
      (ADR-0022, decision 9):
        - FM: name, receive and transmit MHz, power, bandwidth and tones.
        - DMR: name, receive and transmit MHz, power, color code, timeslot, and a talkgroup
          the viewer can see.
    - **Zones and order:** the layout is stored whole, as a plan edit is (ADR-0022,
      decision 6). In it, zones can be renamed, added, removed and reordered, and channels
      moved between zones and reordered. With an edited layout, the channel order follows
      it, with channels in no zone last.

4. **Replaying edits over a pool that changes.** Edits are applied in this order: added,
   then fields, then hidden, then zones. Each change is reported at stage `edit:common` or
   `edit:<plugin>/<profile>`.
    - An edit whose channel is gone is kept and reported as `EDIT_UNUSED` (info). The
      editor lists these and can delete them.
    - A channel new to the pool that the edited layout doesn't hold goes into the layout
      zone with its transformed zone's id. If there is none, it goes into a zone named
      `New`. Either way it is reported as `EDIT_NEW_CHANNEL` (warning).
    - A layout channel that is gone is dropped from the layout silently. A zone left empty
      is kept.

5. **Checks when saving.** Values are checked as the pool checks them. A radio's edits are
   also checked against its profile: name lengths, channels per zone, zone and channel
   counts. Such a breach is refused when saving, rather than fixed later by the fit.

6. **Radio-only settings, later.** A radio layer's channel edit has a `settings` map,
   unused in this milestone. A later milestone lets targets declare settings for channels
   and for the radio that the common IR doesn't have (for example a CPS's own power names
   or scan options). Their values will live there, in the radio's layer.

7. **Editor page.** `/recipes/{id}/codeplug/edit`, opened by an Edit button on the
   Codeplug card. It has:
    - a layer menu (Common, then each radio);
    - a zone filter (every zone, one zone, no zone, hidden);
    - a grid of the layer's result in the card's columns.

    Each editable cell saves on change by htmx, and an edited cell is marked with per-field
    undo. Rows can be hidden, shown, moved to another zone, and moved up or down. A zone
    panel adds, renames, removes and reorders zones. An "Add channel" row adds a channel.
    "Reset layer" removes all of a layer's edits after a confirmation.

8. **Sharing.** Edits are part of the recipe (ADR-0039):
    - a viewer of a shared recipe sees them applied, and sees the editor read-only;
    - Copy takes every layer, for the targets it copies;
    - edits whose channels the viewer's pool lacks don't apply (point 4).
9. **API.** Under `/api/recipes/{id}/codeplug/edits`, with `?layer=` (default `common`):
    - `GET` returns the layer's edits with the unused ones marked;
    - `PATCH /channels/{channelId}` sets fields, and `DELETE /channels/{channelId}/{field}`
      undoes one;
    - `PUT /hidden/{channelId}` hides a channel or shows it again (`true` or `false`);
    - `PUT /zones` sets the layout, and `DELETE /zones` undoes it;
    - `POST /channels` adds a channel, and `DELETE /added/{id}` removes an added one;
    - `DELETE` resets the layer.

    A viewer gets 404 on every change. The Bruno collection gets each request.

## Consequences

- The owner can fix what no transform expresses, for all radios or for one, and the fixes
  survive pool refreshes.
- Every preview and generation replays the edits, which costs little next to building.
- With an edited layout, zones no longer follow the Zones transform. New pool channels are
  flagged as `EDIT_NEW_CHANNEL` rather than placed silently.
- A stale edit stays until the owner deletes it, so a repeater coming back finds its edits.
- Radio layers make a channel's final form depend on four steps (transforms, common edit,
  fit, radio edit). The editor shows each layer's result, and the report says which step
  made each change.

## Alternatives considered

- **Edits as an ordered log of operations:** undo is easy, but replaying a log over a
  changed pool goes wrong when an operation's target is gone. A declarative overlay can
  be checked field by field.
- **Edits as a transform in the chain:** the chain is per recipe, not per radio, and a
  transform's parameters are a form, not a grid. Built-in layers keep the editor's own
  model.
- **Radio edits before the fit:** they would be fitted again and might be undone,
  for example a name cut back. After the fit, with checks against the profile, what the
  owner types is what the radio gets.
- **Edit the generated files:** gone on the next generation, and one format per radio.

## Amendment for step 10a (proposed)

Building the edit model settled details the decision above left open:

- **Where the code lives.** The edits are part of the recipe, so the `recipe` feature keeps
  them: `CodeplugEdits` and `CodeplugEditRepository`. Copy and a target's removal handle
  them there, and `RecipeService` reads and saves them. Replaying, checking and the API
  build the codeplug, so they live in the `generation` feature: `CodeplugEditor`,
  `CodeplugEditService` and `CodeplugEditController`. `CodeplugBuilder` replays the common
  layer after the transforms, so previews and generations get the same codeplug.
- **Values.**
    - Names and scan list names have their spaces tidied and are at most 32 characters.
      A radio's fit shortens them further.
    - Power and bandwidth are taken in any case and stored in lower case.
    - Only the scan list can be cleared (`null`, meaning no scan list).
    - A field the edit cannot set is refused by name, and nothing is saved then.
- **Scan lists.** A scan list edit takes the channel out of every list. It then puts the
  channel in the list with that name, ignoring case, or in a new list with that name.
- **What edits empty is left out.**
    - A zone or scan list that held channels until the edits took them all is left out and
      reported as `EDIT_EMPTIED`. One that was already empty is left alone.
    - Bandwidth set on a DMR channel is ignored and reported as `EDIT_IGNORED`.
- **Unused edits are found when read, not when saved.** Saving doesn't check that the
  channel exists, as the pool can change at any time. `GET` builds the codeplug from the
  viewer's pool to list `unused`, and answers 409 when it cannot be built. Every build also
  reports unused edits as `EDIT_UNUSED`.
- **Step 10a offers the common layer only:** any other `?layer=` is a 404 until step 10e.
  Saving reads, changes and writes the layer. With one owner per recipe, the last save
  wins.

## Amendment for step 10b (proposed)

Building the editor page settled these details:

- **Routes.**
    - The page is `GET /recipes/{id}/codeplug/edit`, and its grid alone (for the zone
      filter) is `GET .../edit/grid?zone=`.
    - Changes are form posts, as the pool's edit forms are:
        - `POST .../channels/{channelId}` with `f.<field>`, where an empty scan list
          means none;
        - `.../undo?field=`, `.../hidden?hidden=`, `.../forget`, and `.../reset`.
    - A cell's save answers with its row, a refused value shown on its cell and nothing
      saved. Delete and reset reload the page.
    - The API gains `DELETE /channels/{channelId}`, which removes every edit of a channel,
      for unused ones.
- **Each save builds the codeplug again** to send the row back as the edits leave it, as
  the preview does on each request (ADR-0032).
- **Hidden channels** are listed with the transforms' values and a Show button. Their cells
  can't be edited until shown.
- **The grid lists the preview's row budget** of channels (2,000 by default), with a note
  to choose a zone for the rest. Rows have the card's columns, each linking its pool record
  for the values the editor leaves to pool edits.
- **Stored edits are read by hand.** A cleared field is a JSON null inside a map, which a
  typed read refused. This was found building 10b and fixed there.

## Amendment for step 10c (proposed)

Building zone editing settled these details:

- **The layout is stored whole**, as `zones` (each with id, name and channel ids in order)
  and `unzoned` (the channels it puts in no zone, so they aren't taken for new ones). The
  first change in the editor starts from the transforms' zones, so it takes over the whole
  layout.
- **Applying a layout**, after the field edits and the hidden channels:
    - a channel the layout doesn't place, new to the pool, joins the laid-out zone with its
      transformed zone's id, or else a zone `New` (`zone-new`) added at the end. It's
      reported as a warning, `EDIT_NEW_CHANNEL`;
    - a channel gone from the codeplug leaves the layout silently, and is not an unused
      edit. A hidden channel keeps its place for when it is shown again;
    - the channels follow the layout's order, zone by zone, then those in no zone;
    - a laid-out zone left empty is kept, since the owner made it. Emptied scan lists are
      still dropped. `EDIT_ZONES` notes that the layout was applied.
- **Rules.** Zone names are trimmed, required, at most 32 characters, and unique ignoring
  case; ids are required and unique; at most 5,000 zones, a guard only (250, first chosen, refused
  any edit of a large pool's layout, whose transforms make a zone per site). Channel ids aren't checked against
  the codeplug, so a gone one comes back with its channel.
- **A channel may be in several zones**, as the transforms allow. A move takes it out of the
  zone it's moved from only. Removing a zone sends its channels that are in no other zone to
  no zone.
- **Editor.**
    - A Zones panel above the grid renames zones (on change), moves them up and down,
      removes them, adds a zone, and undoes the layout.
    - Each row has a zone menu that moves the channel out of the zone the filter shows (or
      its first zone) into the one chosen. Up and down buttons appear when the filter shows
      one zone, whose order the grid then follows.
    - Zone changes send back the panel and the grid together, with a refusal on the panel.
      Every request carries the filter as `zone`, and a filter for a zone that is gone falls
      back to every zone.
- **One way to show edits, everywhere on the page** (the owner's review of 10c):
    - Each section (Zones, Channels, unused edits) is a card that folds. Zones and unused
      edits start folded, Channels open; each stays as the owner left it, through swaps
      and reloads, for the browser session.
    - A section with edits has an "edited" tag on its title and, for the owner, its undo:
      **Undo zone edits** drops the layout, and **Undo channel edits** drops every channel
      field edit and hidden channel but keeps the layout. A cell save updates the
      Channels title out of band.
    - An edited cell is highlighted with its own undo: a channel's fields, as in 10b; a
      zone's name (back to the transforms' name); a zone's channels (back to the
      transforms' channels: those it gained go to their own zone, or to no zone when in no
      other, and those it lost come back); and a channel's zone (back to the transforms'
      zone, while that zone is still laid out). A zone added by hand is tagged "added".
- **Routes.** The API gains `PUT .../zones` (the whole layout), `DELETE .../zones` (undo)
  and `DELETE .../channels` (undo the channel edits). The page posts to `.../zones` (add), `.../zones/{zoneId}/name`, `/move?delta=`,
  `/remove`, `.../zones/undo`, `.../channels/{channelId}/zone?from=&to=` and
  `.../channels/{channelId}/move?delta=`, with the undos `.../zones/{zoneId}/undo?field=name`
  or `channels`, `.../channels/{channelId}/zone/undo` and `.../channels/undo`.

## Amendment for step 10c2 (proposed)

The owner asked for the editor to be tuned before going further. Measured on a throwaway
instance with a made-up pool of 3,000 channels in 400 zones:

| | Before | After |
| --- | --- | --- |
| Editor page | 1 s, 79 MB | 0.13 s, 540 KB (20 KB gzipped) |
| Codeplug build (every request) | ~400 ms | ~55 ms |
| Cell save | ~0.45 s | ~0.12 s |
| Zone change | the whole layout and grid | 0.17 s, 37 KB gzipped |

What changed:

- **The grid sends a page at a time** (`dmr.generation.editor-page-rows`, 100). Its last
  row fetches the next page when scrolled into view (`hx-trigger="revealed"`,
  `GET .../edit/rows?zone=&offset=`). The preview's 2,000-row budget no longer applies to
  the editor.
- **The Zones body loads when its section first opens** (`hx-trigger="intersect once"`,
  `GET .../edit/zones`). The section headers, with their "edited" and undo, stay in the page.
- **One shared zone list.** Each row had a menu of every zone: 400 zones on 2,000 rows was
  half the page. A row's zone is now a field with the zone names as suggestions (a
  `datalist`), and the server matches the name ignoring case, as names are unique.
- **Smaller swaps.** The filter swaps only the grid. A zone change sends back the Zones
  body, with the grid's first page and both headers out of band. Zone controls carry the
  filter by including `#editor-zone`.
- **Gzip** for pages, fragments and JSON (`server.compression`): the grid's repeated markup
  shrinks about twentyfold.
- **The build.** Two fixes outside the editor that also speed the recipe page's preview
  and generation:
    - The Order transform rebuilt the set of zoned channels once per channel, which was
      quadratic and took 330 ms of the 400. It now builds it once. The "simplex only" key
      of each zone is also worked out once rather than at each comparison.
    - Selection read each DMR repeater's talkgroup plan in its own query. It now reads them
      all in two, chunked.
- **Not done: a saved copy of the built codeplug** between requests. With the build at
  about 55 ms it isn't worth the risk of showing stale data after a pool or recipe change.
- **Found on the way:** the 250-zone guard of 10c refused any zone edit of a pool whose
  transforms made more zones than that. It is now 5,000.

## Amendment for step 10d (proposed)

Added channels, as built:

- **Stored whole in the layer** (`added`, in the order added): each with its id
  `hand-<n>` (one past the highest in use), the id of the zone it was added to, and its
  checked values as text. A DMR one keeps its talkgroup's network, number and name as the
  pool had them when it was saved, so building the codeplug needs no lookup, and a viewer of
  a shared recipe sees the channel even without that talkgroup in their own pool.
- **Checked as the pool checks a hand-added record**, with the pool's own readers for MHz,
  tones and color code. Fields of the other mode are refused, not dropped. The transmit
  frequency defaults to the receive one, power to high and FM bandwidth to wide. A DMR
  talkgroup must be one the viewer can see (their own or a shared one); a timeslot is 1 or 2.
  A guard of 1,000 added channels per layer.
- **Part of the starting point.** Added channels go into the codeplug before every other
  edit. Without a zone layout, each goes last in the zone it was added to, in `New` (with a
  warning) when that zone is gone, or in no zone. With a layout, the layout places it, and
  adding one puts it in the layout's zone. Zone undo and the editor's marks count added
  channels as part of the transforms' zones, so adding one doesn't mark a zone edited.
- **Changing one** changes its stored record and checks it again: name, power, bandwidth
  and scan list in the grid as for any channel, and its frequencies too. There is no undo,
  as there is no transformed value to return to; its mode can't change. Remove takes it out
  of the layer, the layout and the hidden channels. Reset removes added channels; "Undo
  channel edits" keeps them.
- **API:** `POST .../edits/channels` (`201` with the new id and the edits; `zone` is a zone
  id), `DELETE .../edits/added/{id}`. The editor's form takes the zone by name, as the row's
  zone field does.
- **Editor:** an "Add a channel" section, folded, owner only, with its count in the header.
  Choosing FM or DMR redraws the form, keeping what was typed. After adding, the mode, zone
  and network stay for the next one. Added rows carry an "added" badge and a Remove button.

## Amendment for step 10e (proposed)

Radio layers, as built:

- **One pipeline for all three uses.** `CodeplugBuilder.fit` fits the common result to a
  radio, applies that radio's layer at stage `edit:<plugin>/<profile>`, and fits again. The
  preview's radio views, generation and the editor all call it, so what the editor shows is
  what the radio gets. Without radio edits the second fit is left out, as it would change
  nothing; with them, anything it changes (a pool grown past the radio, say) is in the report
  at stage `fit`.
- **The layer's starting point** is the common layer's result fitted to the radio: its
  zones and ids are the fit's, so a split zone's parts are `zone-x-1`, `zone-x-2`. Undo in a
  radio layer goes back to the fitted value, not the transforms'.
- **Checked against the radio when saved** (`RadioLimitCheck`): every change of a radio
  layer is replayed over the fitted codeplug before and after, and a breach the change brings
  is refused, naming the limit; one that was there already isn't the change's. The checks:
  the radio's modes and timeslots, channel, talkgroup, zone and scan list counts, channels a
  zone and a scan list, and channel, zone and scan list name lengths. The common layer keeps
  its 32-character names; each radio's fit shortens them.
- **Everything the common layer has**, in each radio's layer: fields, hidden channels, zones
  and added channels. A radio's added channels are `hand-r<n>`, so they never share an id
  with the common layer's `hand-<n>`.
- **Layers are the recipe's targets.** Any other `?layer=` is a 404. Removing a target
  deletes its layer (as built in 10a), so adding it back starts with none.
- **`settings` is reserved:** the document's `settings` (channel id to setting to value) is
  read and written back as stored, and dropped with its channel's edits. Nothing sets it yet.
- **Editor.** Tabs above the sections: Common, then each radio of the recipe, as links to
  `/recipes/{id}/codeplug/edit?layer=`. A tab names the radio alone, with the target's
  plugin in its tooltip; two targets for the same radio show the plugin too.
- **Edits are marked where they show** (the owner's review of 10e). A layer's tab carries
  "edited" while the layer holds any edit; every change sends the tabs back out of band, so
  the mark follows a first edit or a last undo at once. The recipe's Codeplug card names the
  layers with edits, says which of them its view shows (a radio's view shows the common
  layer's and its own; raw shows none), and marks those views "(edited)" in its menu. A layer
  holds edits exactly while it has a row, as an emptied one is deleted.
- **Reset is the layer's** (the owner's review of 10e). It sits under the tabs, beside what
  the chosen layer is, named for it ("Reset Baofeng DM-32UV edits"), and shows only while that
  layer holds edits. It resets that layer alone and comes back to it; the other layers keep
  theirs. There is no reset of every layer: the tabs' marks show which ones to reset. The page
  header now describes the layers in general. A radio's page says what its edits apply to and
  lists the radio's limits. Every request of the page carries the layer through one
  `hx-vals:inherited` on the sections, so no route or template builds it in. A refusal no
  cell shows (a zone or the whole codeplug past a limit) is listed on its row or on the Add
  form. The Codeplug card's Edit button opens the layer of the radio view it shows.

