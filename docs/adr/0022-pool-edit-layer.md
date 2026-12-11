# ADR-0022: Pool editing as each user's own layer over the merged pool

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context

Step 1e is workflow step 2 (PLAN.md §2): the user fixes up what the sources brought in
before building a codeplug. Imports leave gaps: CPEditor codeplugs carry no callsigns or
positions (ADR-0021), and sources disagree. The plan fixes the outline:

- edits are the user's own and survive re-imports;
- edited and source values are shown side by side, with undo per field;
- a user can add a record by hand, or hide one from their pool.

The owner decided on 2026-12-11 that talkgroup plans can be edited in this step too, so a
hand-added DMR repeater can have a plan.

Pool rows are shared (`owner_id` null, from feeds in M3) or private to one user. Their values
are recomputed from the sources' records on every import (ADR-0019), so an edit cannot be
written into the row: the next import would overwrite it, and on a shared row every user
would see it.

## Decision

1. **Edits are kept apart from the merged values,** one record per user and pool row:
    - `repeater_edit (account_id, repeater_id, fields, hidden, plan_edited)`
    - `simplex_edit (account_id, simplex_channel_id, fields, hidden)`

    `fields` maps a field name to its edited value, as text. A JSON `null` means the user
    cleared the field: an edit to "no value" differs from no edit. Imports never touch these
    tables, so edits survive re-imports. They are deleted with their user or their pool row.

2. **What a user sees is the merged row with their edits laid over it.**
    - In the pool lists and counts this is done in SQL: the row is joined to the viewer's edit,
      and each field is the edited value when the edit has that key.
    - On the detail pages it is done in Kotlin, which also shows the merged value beside each
      edit.
    - Codeplug generation (step 1g) reads the same overlaid values as the pool lists.
3. **Editable fields.**
    - Repeaters: callsign, name, color code, tones, position, city, region, country, network
      and status.
    - Simplex channels: name, color code and tones.
    - Frequencies and mode identify a record across sources and imports, so they cannot be
      edited. A record with a wrong frequency is hidden, and a correct one added by hand.
4. **Saving a form changes only the fields the user changed.** The form also sends the values
   it showed. A field whose submitted value equals the value shown is left alone. A changed
   field becomes an edit, unless it now equals the merged value, in which case its edit is
   removed. A source changing a value while the form is open therefore doesn't turn into an
   edit.
5. **Undo is per field.** It removes that field's key from the edit, so the merged value shows
   again. Undoing a plan edit removes the user's plan.
6. **A plan edit is a whole plan.** Following ADR-0012, a repeater's plan is always one plan,
   never a mix of sources. Editing it copies the plan in use (the highest-priority source's)
   into `repeater_plan_edit (account_id, repeater_id, talkgroup_id, timeslot)` and sets
   `plan_edited`. From then on, that copy is the user's plan for that repeater, and source plan
   changes are shown but not applied. A talkgroup added to a plan is looked up among the
   talkgroups the user can see. If none matches, it is created as the user's own.
7. **Hidden records** leave the user's pool lists and counts, and later their recipes, until
   the user shows them again. A "Hidden too" filter lists them.
8. **Records added by hand** are rows private to their user, marked `manual`. Their values are
   stored in the row itself and edited there; there is no layer, as nothing else writes them.
    - Sources never match them, so an import cannot merge into a hand-made record.
    - A hand-added DMR repeater starts with an empty plan of its own.
    - They are deleted, not hidden.
9. **Values are checked like an import's.**
    - Callsigns are stored upper case.
    - Color codes run 0–15.
    - Tones may be typed as `110.9`, `C1109`, `023`, `D023N` or `D023I`, and are stored in the
      canonical form (ADR-0012).
    - A position needs both latitude and longitude, and a country is two letters.
10. **The pool list flags missing data:**
    - **Red** when a codeplug can't be built without it (ADR-0013): the color code of a DMR or
      mixed repeater or a DMR simplex channel, and a DMR repeater's talkgroup plan (a "TGs"
      column counts the plan in use).
    - **Yellow** when it is only good to have: callsign, place, and a DMR repeater's network.
    - A click anywhere on a row opens the record (owner, 2026-12-11).
11. **API.**
    - `PATCH /api/pool/repeaters/{id}` (and `/simplex/{id}`) takes a JSON object of fields to
      edit; `null` clears a field.
    - `DELETE .../edits/{field}` undoes one field.
    - `PUT .../hidden` hides or shows the record.
    - `PUT`/`DELETE /api/pool/repeaters/{id}/plan` sets or undoes the user's plan.
    - `POST /api/pool/repeaters` (and `/simplex`) adds a record by hand, and `DELETE` on it
      deletes it again.

## Consequences

- A user's edits on a shared row are theirs alone; other users see the merged values.
- Matching across sources uses merged values only. A callsign added by edit doesn't help a
  later import match a record; position and the source's own key still do.
- A field edit outlives later source changes to that field, with no notice beyond the side
  by side view. A "source changed since your edit" hint can come later if it is missed.
- The pool list's SQL becomes a join with the viewer's edits. Every reader of pool values for
  a user must go through it.

## Alternatives considered

- **Write edits into the row, or into a "manual" source record that wins the merge.** On a
  shared row every user would see one user's edit. A manual source would also need a source
  row per user and would join matching and retirement, where edits do not belong.
- **Merge a user's plan edits with the source plan (add and remove lists).** This mixes plans,
  against ADR-0012, and leaves an edit meaning something else after the source plan changes.
- **One form value per field, with blank meaning "no edit".** This cannot express "clear this
  field" for an optional field, and turns every field shown into an edit when saved.
