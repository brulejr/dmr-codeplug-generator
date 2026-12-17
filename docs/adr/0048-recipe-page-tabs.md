# ADR-0048: The recipe page in tabs

- Status: accepted (2026-12-17); decisions 2 to 4 tuned by the owner at step 13b (2026-12-17)
- Date: 2026-12-17

## Context

The recipe page puts its whole edit surface in a narrow right-hand column of four stacked
cards (Recipe, Transforms, Target settings, Sharing), beside Generate and the Codeplug. The
owner finds it busy and clunky: it is hard to see what is being edited or where Save is.

- The Recipe card is one form of about fifteen fields with its only Save at the bottom,
  usually out of sight.
- Each card saves its own way: the Recipe form on Save (and the target list inside it only
  then), transform steps at once with a Save settings button per step, each target's
  settings with its own button and files at once, sharing at once.
- Targets are added and ordered in the Recipe form but set up in another card.
- Every card is editable all the time, so nothing marks what is being changed and nothing
  says a change is not saved.

The owner weighed tabs, a settings-style side menu, a drawer, edit in place and a dialog
(2026-12-17) for clarity, room, how much JavaScript each needs (htmx is the page's
mechanism) and server work, and chose **tabs**. The rest of this record is the design that
goes with that choice.

## Decision

1. **Tabs, each its own URL.** The recipe page becomes five tabs under a common header
   (the name, the targets, Delete):

    | Tab        | URL                        | Holds                                                                    |
    | ---------- | -------------------------- | ------------------------------------------------------------------------ |
    | Overview   | `/recipes/{id}`            | Generate, Generations, the Codeplug card                                 |
    | Selection  | `/recipes/{id}/selection`  | name, sources and places, networks and modes, channel defaults, contacts |
    | Transforms | `/recipes/{id}/transforms` | the chain, with the Codeplug card beside it                              |
    | Targets    | `/recipes/{id}/targets`    | the target list, then one target's settings and files                    |
    | Sharing    | `/recipes/{id}/sharing`    | who it is shared with                                                    |

    The tab bar is a `nav nav-tabs` of plain links, drawn by the server with the current tab
    marked, as the codeplug editor's layer tabs are. The layout already boosts links
    (`hx-boost` on the body), so a tab change is an htmx swap with the URL pushed, the Back
    button works and a tab can be bookmarked, with no tab code of our own. Each GET renders
    only its own tab, so the Codeplug is built only on Overview and Transforms.

2. **One way of saving.** A tab holds at most one form with fields to save at a time, and
   that form ends in a **save bar**: Cancel and Save, kept on screen with `position:
sticky`, saying "Unsaved changes" once a field changes. Save posts the form and the
   response replaces it, staying on the tab, with "Saved" in the bar or the errors by their
   fields. Cancel fetches the form again. List actions (add, remove, reorder a transform or
   a target, share, unshare, upload, remove a file) keep saving at once, as now; a removal
   that loses something asks first.

3. **Changes shown, field by field, and a guard for them**, the only new JavaScript, in
   `console.js`, shared by every tab. Each field of a `data-save-bar` form carries its saved
   value (`data-saved`), so the page knows what differs from what is saved:
    - a changed field is marked (a bar down its side, its control tinted) and gets an
      **Undo** that puts back its saved value; a list changed by round trips (the targets)
      is marked by the server and its Undo asks for the saved list back;
    - its panel says Changed, the save bar counts the unsaved changes (Save and Cancel are
      off while there are none), and **the tab itself is marked** with a dot;
    - while anything is changed, leaving by a link (a tab, a sidebar link, another step or
      target) asks through the app's confirm dialog, and closing the window through the
      browser's own prompt. The Back button is not guarded: htmx restores the page from its
      history without a request.

4. **Selection in panels.** The Recipe form, without its target list, becomes one form of
   separate panels (cards, in two columns on wide screens): Name; Sources and places
   (sources, hand-added records, country, regions, simplex); Networks and modes; Channel
   defaults (power, FM bandwidth); DMR contacts. The save bar ends the form, below every
   panel, and stays on screen whichever panel is in view. Above it, the selection's counts (repeaters, simplex channels, talkgroups,
   contacts, what is left out), refreshed with each save. Saving no longer reloads the whole
   page; the header is refreshed out of band when the name changes.

5. **Transforms one at a time.** The chain is a list of compact rows (number, name, a
   one-line summary of its settings, up, down, remove, Edit). Edit opens that step's
   settings under its row, with the save bar and its fields tracked as on Selection
   (decision 3); the others stay closed. Cancel closes the step; a saved step closes too,
   its row's summary showing the new settings. The open step is in the address
   (`?edit=1`). The Codeplug card
   sits beside the list on wide screens (below it on narrow ones) and reloads on
   `recipe-chain-changed`, as now.

6. **Targets in one place.** The target list moves out of the Selection form into the
   Targets tab, above the targets' settings. Adding, moving and removing a target are saved
   at once, like the chain; removing one whose files are uploaded asks first, and its files
   go with it as they do today. Below the list, one target's settings and files at a time,
   chosen by pills (one per target, marked when a required file is missing), the values in
   a form with the save bar and its fields tracked (decision 3). Uploading and removing a
   file are saved at once. The chosen target is in the address (`?target=`).

7. **The new-recipe form**: replaced by the amendment for step 13a below. (As first written
   it stayed unchanged; it was in fact a side column of the Recipes list, with the same
   problems as the recipe page's cards.)

8. **The shared recipe page takes the same tabs**, read-only: Overview, Selection,
   Transforms and Targets as summaries without forms, no Sharing tab, and Copy in the
   header.

## Consequences

- What is being edited is the one tab, step or target on screen, and Save is always in
  view.
- The page renders less: one tab at a time, and the Codeplug only where it is shown.
- A tab change is one small request; entering Transforms builds the Codeplug, as opening
  the page does today.
- The Codeplug is not on screen while the selection or a target is edited; its counts are
  (decision 4), and Overview is one click away.
- Targets now save at once rather than with the form: removing one is no longer undone by
  leaving without saving, hence the confirm.
- Old bookmarks to `/recipes/{id}` still land on the recipe (Overview).
- The guard is JavaScript and is checked by hand; everything else is server-rendered and
  tested with the existing MockMvc integration tests.

## Alternatives considered

- **A side menu of sections**, like a settings page: as clear and roomy, better past ten
  sections, but five do not need it and it departs from the codeplug editor's tabs.
- **A drawer** with tabs over a read-only summary: keeps the Codeplug partly in view, but
  half the room, an overlay to manage (about 40 to 80 lines of JavaScript to open and close
  it around htmx swaps), no bookmarks, and a rebuild of the Codeplug behind it on every save.
- **Edit in place**, one card at a time: least work and pure htmx, but keeps the narrow
  column and its long page.
- **A dialog**: the owner ruled it out; it also stacks the `hx-confirm` dialog on a modal,
  which Bootstrap handles badly.

## Amendment for step 13a (accepted 2026-12-17)

The owner asked (2026-12-17) for the Recipes list to get the same treatment, and chose a short
new-recipe page over moving the whole form to a page of its own:

1. **The Recipes list** takes the page's whole width, with a **New recipe** button in the page
   header; the side column with the form is gone.
2. **`GET /recipes/new`** asks only what a recipe needs to exist: its **name and targets** (the
   first switched-on target to start with), with Create and Cancel. The target list is the same
   template as the Selection form's (`targetList.kte`) and its buttons still post to
   `/recipes/targets`.
3. **Create** saves the name and targets over a new recipe's defaults (every source, hand-added
   records and simplex included, both modes) and opens the new recipe's **Selection** tab with
   "Created" and a prompt to choose what it selects. Landing on Selection rather than Overview
   also spares a Codeplug built from the whole pool before anything is chosen.
4. **Targets as bullets.** The Recipes list's Targets columns (own and shared) and the recipe
   page's header list each target as a bullet rather than joined by commas; the shared recipe
   page's header too.

5. **More in the Recipes list** (the owner asked, 2026-12-17, as the table was sparse). Each of
   the owner's recipes shows, from one query (`RecipeRepository.listings`, reading the share,
   edit, file and run tables beside the recipe, as the admin pages count across features,
   ADR-0036), and never a selection from the pool:
    - under its name, badges for how many people it is **shared** with, **edited** when its
      codeplug has hand edits, and each of its transforms **switched off** by an admin;
    - on each target's bullet, **not loaded** or **off**, and each **required file not
      uploaded** yet, the reasons a generation would fail;
    - **Selects**, two lines built from the recipe alone: where (regions, else the country,
      else Everywhere; the sources when chosen, networks, one mode, no simplex) and how (the
      transform chain by name; contacts with their countries and limit);
    - **Last generated**: the latest run's outcome and time, linking to the run, or Never.

   The Shared with me table stays as it was, the targets as bullets aside.

This keeps one form per thing: everything past the name and targets is edited where it will
always be edited, the recipe's tabs.

## Amendment: the Selection tab is named Sources (accepted 2026-12-17)

At the owner's request the tab shown as **Selection** is labelled **Sources**, as is its card on
the shared recipe page. Only the label changes: its address stays `/recipes/{id}/selection`, and
the code and this record keep calling it the Selection tab.

## Amendment for steps 13f and 13g: tabs in pipeline order (accepted 2026-12-17)

The owner (2026-12-17) reads a recipe as a pipeline: from Sources to Targets through filtering,
transforms and hand edits. The transforms (rules, run again on every pool change) and the
codeplug's hand edits (kept on top of the result) are separate concerns, and the edits are the
last step before generating. The tabs follow that order:

| Tab        | URL                        | Holds                                                         |
| ---------- | -------------------------- | ------------------------------------------------------------- |
| Overview   | `/recipes/{id}`            | Generate, Generations, the Codeplug card                      |
| Sources    | `/recipes/{id}/selection`  | name, sources and hand-added records, DMR contacts            |
| Filters    | `/recipes/{id}/filters`    | places (country, regions, simplex), networks and modes, channel defaults |
| Transforms | `/recipes/{id}/transforms` | the chain, with the Codeplug card beside it, read-only        |
| Targets    | `/recipes/{id}/targets`    | unchanged                                                     |
| Edits      | `/recipes/{id}/edits`      | the codeplug editor: its layers, zones, channels, radio settings |
| Sharing    | `/recipes/{id}/sharing`    | unchanged                                                     |

1. **Sources and Filters (13f).** The Selection form splits in two, each a form of its own with
   the save bar and the selection counts above it. Each posts only its own fields and the
   server keeps the rest as saved (`RecipeForm.withSources`, `withFilters`), so one tab's save
   never resets the other's. Channel defaults (power, FM bandwidth) are neither sources nor
   filters; they go on Filters, as the fields that shape what was chosen, rather than on
   Transforms, whose steps save one at a time. The shared page splits the same way.
2. **Edits (13g).** The codeplug editor becomes a tab, after Targets, since its radio layers
   follow the targets, and as the last step before generating. Its layer tabs (Common, then one
   per radio) sit under the recipe's tabs; the old address, `/recipes/{id}/codeplug/edit`,
   redirects to it with its layer and zone, and the editor's own requests keep their
   addresses. The Codeplug card on Transforms and Overview loses its Edit button, so edits are
   made only on Edits; its note of the hand edits links to the tab, at the layer of the view
   shown. The layer tabs already mark the layers holding edits, so the recipe's tab carries no
   count, which would have to be looked up for every tab. A shared recipe's viewer has the
   Edits tab read-only, as the editor already serves it to them (ADR-0045).
