# ADR-0038: How shared imports are seen

- Status: accepted (2026-12-13)
- Date: 2026-12-13

## Context

ADR-0035 lets the owner of a private source (an import) share it read-only with named
users, who then see it, see its records in the pool and can select them in recipes,
"as the source last delivered them, under their own edits", without the owner's pool edits
or hidden records. Step 6c builds that.

The pool merges one owner's private sources into one row per repeater or simplex channel
(§6.2): if the owner's shared import and another of their imports report the same
repeater, the row holds values from both. Showing that row to the user would leak the
other import. Every source's own record is kept beside the row, in its provenance.

## Decision

- **`source_share (source_id, account_id)`.** The owner of a private source shares it
  with a user by username (case ignored), from accounts that have logged in at least
  once, and takes it back. Not with themselves; a username two accounts share is refused
  as ambiguous. Shared feeds (no owner) are already everyone's and cannot be shared.
- **What the user sees of a shared row is the shared source's own record.** For someone
  else's private row with a live record from a source shared with the viewer, the pool
  reads the values from that source's provenance (the highest-priority one, if several
  are shared), not the owner's merged values. Frequencies and mode come from the row, as
  the merge matched on them. The viewer's own edits lay over those values as on any row,
  and the viewer's hidden flag applies; the owner's edits and hidden flags never do.
- **One visibility rule for sources.** A source is visible to a viewer when it is shared
  (no owner), theirs, or shared with them. Every place that lists a row's sources, its
  records or its talkgroup plans uses that rule, so the owner's other imports, and the
  talkgroup plans they give, never show. The rule lives in `CatalogRepository.visibleSource`
  and `IngestRepository.VISIBLE`.
- **Read-only.** The user cannot change the source's settings, upload to it, run it,
  delete it or share it on (403). They can see its page and its run history.
- **Taking it back.** Removing the share, or deleting the source, removes its records from
  the user's pool at once. A recipe of theirs that selected it then selects nothing from
  it; its preview and generation show that.
- **API.** `GET /api/sources/{id}/shares`, `PUT` and `DELETE /api/sources/{id}/shares/{username}`,
  owner only. The source page has a Sharing card for the owner; the user sees "shared by
  <owner>" on the source and in the sources list.

## Consequences

- A friend's view of a shared repeater can differ from the owner's: the owner sees their
  merge and their edits, the friend the shared import's record and their own edits.
- The run history is shared with the source, including uploaded file names and run
  warnings. An owner who names files after themselves shares those names.
- Reading a shared row's values from its provenance costs one indexed lookup per private
  row of someone else's in each pool query. On a copy of the dev database (about 5,000
  repeaters) the pool list took about 0.08 s and recipe previews 0.08–0.3 s, as before.

## Alternatives considered

- **Showing the owner's merged row.** Simplest, but leaks the values of the owner's
  unshared imports whenever two of them report the same repeater.
- **Copying the shared records into the user's own pool.** Independent of the owner's
  merge, but stale until copied again, and it doubles rows the owner can no longer retire.
- **Hiding the run history from the user.** Keeps file names private, but leaves the user
  unable to see when the source last ran or why a run failed.
