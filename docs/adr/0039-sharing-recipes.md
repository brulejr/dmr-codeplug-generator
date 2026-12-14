# ADR-0039: How shared recipes are seen and copied

- Status: accepted (2026-12-13)
- Date: 2026-12-13

## Context

ADR-0035 lets a user share a recipe read-only with named users, who see it in a "Shared
with me" list, open it with a Codeplug preview built from what they can see, and copy it
into their own recipes without its uploaded base files or the sources they cannot see.
They cannot generate from it as it stands. Step 6d builds that. ADR-0038 already decides
what a user sees of the pool when imports are shared.

## Decision

- **`recipe_share (recipe_id, account_id)`.** The owner shares a recipe with a user by
  username, picked as in ADR-0038: case ignored, someone who has logged in, not the owner,
  and not a name two accounts share. Deleting the recipe or the account removes the share.
- **Two lookups.** Everything that changes a recipe, lists its uploaded files, shares it
  or generates from it keeps finding only the viewer's own recipe, so for a shared one it
  answers 404, as for a recipe that does not exist. Only reading it uses the wider lookup,
  the viewer's own recipe or one shared with them: `GET /api/recipes/{id}`, its preview,
  its Codeplug and its page.
- **The shared page is its own read-only page.** `/recipes/{id}` shows a recipe shared with
  the viewer on a separate template, marked "shared by <owner>": what it selects from the
  viewer's pool, its Codeplug, its selection, transforms and targets, and a Copy button.
  It has no Generate card, no forms, no target settings and no generation history. Of the
  recipe's selected sources it names only those the viewer can see, and counts the rest.
- **The preview is the viewer's.** Its counts and Codeplug are built from the viewer's own
  pool under ADR-0038's visibility rule, with the viewer's edits. The owner's private
  sources that are not shared with the viewer add nothing, and their names do not show.
- **Copy.** `POST /recipes/{id}/copy` (and `/api/recipes/{id}/copy`) works only on a recipe
  shared with the viewer. The copy is a new recipe of the viewer's, named "<name> (copy)",
  or "(copy 2)" and on when that is taken. It takes the selection, expansion, transforms,
  contacts, targets and the targets' settings. It leaves out the sources the viewer cannot
  see and every uploaded file, since a base codeplug carries its owner's radio settings.
  It counts against the viewer's recipe limit. The copy opens with a note listing what was
  left out; the API returns the same list. Nothing links the two recipes afterwards.
- **API.** `GET /api/recipes/shared`; `GET /api/recipes/{id}/shares`, `PUT` and `DELETE
/api/recipes/{id}/shares/{username}` for the owner; `POST /api/recipes/{id}/copy`.

## Consequences

- The owner's recipe settings, transforms and target settings are visible to the people it
  is shared with, and copied with it. Uploaded files and their names are not.
- A shared recipe's Codeplug can differ between the owner and the viewer, and between
  viewers, because each sees their own pool.
- A copy whose target needs a base file cannot generate until the viewer uploads their own;
  the note after copying and the recipe's Generate card say so.

## Alternatives considered

- **Showing a shared recipe on the owner's page with the controls hidden.** One template
  fewer, but every form on it would need a read-only case, and one missed would offer a
  change the server then refuses.
- **Copying the base files too.** Saves the viewer an upload, but hands them the owner's
  radio settings, which ADR-0035 keeps private.
- **Keeping a link from the copy to the original.** Would let the viewer pull later changes,
  but ADR-0035 chose independent copies.
