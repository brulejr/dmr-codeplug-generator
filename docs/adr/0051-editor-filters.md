# ADR-0051: Filters on the codeplug editor's channels, zones and scan lists

- Status: accepted (2026-12-18)
- Date: 2026-12-18

## Context

Issue #79 asks for better filters on the Edits tab, such as a full-text search, by zone and by
state.

The codeplug editor (ADR-0045) has one filter. The grid's **Show** menu picks every channel,
one zone, the channels in no zone, the hidden ones, or (since step 15b) one scan list. On a
large recipe there are thousands of channels in hundreds of zones. Finding "the Burke
repeaters", "every FM channel in New Hampshire" or "what I edited" means scrolling. The Zones
and Scan lists panels list every zone and list, with no filter at all.

The owner chose:
- for the grid: a text search, a state or region menu, mode and band, and an edit status;
- a search box in each panel;
- filters kept in the page's address.

## Decision

### Step 16a: the grid's filters

1. **The filters**, which combine with each other and with the Show menu (all must match):
    - **Search** (`q`): text found anywhere, ignoring case, in the channel's name, its
      repeater's callsign or city, its talkgroup, its zone or its scan list.
    - **Region** (`region`): the state or province of the channel's repeater, as the short
      form the transforms use (`VT`, `NH`), offered from the regions the layer's channels are
      in. `none` picks the channels without one (simplex, added by hand).
    - **Mode** (`mode`): `dmr` or `fm`.
    - **Band** (`band`): `VHF`, `UHF` and the other bands the Zones transform names. The band
      names move from `transform-core` into the plugin API (`pluginapi.radio.Bands`), so the
      editor and the transforms name bands the same way.
    - **Status** (`status`): `edited` (any field, setting, zone or hide edit), `added` (added
      by hand) or `hidden`. Hidden leaves the Show menu for here. An old `zone=hidden` address
      still works, read as `status=hidden`.

2. **One filter object**, `EditorFilter` (`zone`, `q`, `region`, `mode`, `band`, `status`),
   bound on every editor request in place of today's lone `zone`. Templates build their query
   strings from it, so every save, move and undo keeps the grid as it was filtered.

3. **Kept in the address.**
    - The Edits tab reads the filters from its URL.
    - A change to a filter swaps the grid, and its answer pushes the tab's address with the
      filters (`HX-Push-Url`).
    - Reload, Back and a bookmark therefore keep them. Changing layer keeps them too, except
      the zone and scan list, which belong to one layer.

4. **The grid says what it shows**: "*n* of *m* channels", with a Clear button when any
   filter is set.

5. **Moving channels up and down** within a zone or scan list is offered only when the Show
   menu's zone or list is the only filter. Moving within a narrowed list would jump over rows
   that aren't shown.

### Step 16b: the panels' search boxes

6. **The Zones and Scan lists panels each get a search box** (`zq`, `sq`). It narrows the
   panel's rows to names containing the text, ignoring case, and says "*n* of *m*". A zone's
   settings follow its row.

7. **The panel searches are kept in the address and through the panel's changes**, as the
   grid's filters are.

8. **Adding a zone or list clears its panel's search**, so the new row shows. Renaming one
   so that it no longer matches keeps the search; the count then shows that one is hidden.

## Consequences

- A large recipe's channels can be found by place, kind and what was done to them, and the
  view survives every edit and a reload.
- Every editor route takes the filter object. Routes and templates that used `zone` change
  together, but a test already covers each route.
- The text search runs over every row on each request, in memory. That is fine for the
  3,000-channel pool that step 10c2 measured. There is no index.
- `Bands` moves into the plugin API: a small API addition, used by the transforms and the
  editor alike.

## Alternatives considered

- **Filtering in the browser.** Rejected: the grid is sent a page at a time (step 10c2), so
  the browser never has every row.
- **One free-text query language** (`region:VT mode:fm burke`). Rejected: menus are easier to
  find and to see, and they say what values there are.
- **Filters that reset on reload.** Rejected by the owner.
