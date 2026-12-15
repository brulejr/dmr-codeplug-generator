# ADR-0044: Codeplug preview views: raw, common and per radio

- Status: accepted (2026-12-15)
- Date: 2026-12-15

## Context

The Codeplug card on the recipe page (ADR-0032) shows the codeplug after the transform
chain, before the fit to a device. What a radio actually gets is visible only by
generating and opening the ZIP's files. That is how issue #50 went unseen: the `~N` channel
names are made by the target as it writes. ADR-0032 offered a per-radio preview and left it
for later.

The owner asked (2026-12-15) for a menu on the card to choose among three forms of the
codeplug:

- raw, before the transforms;
- common, after them, which stays the default;
- device-specific.

A CHIRP-like editor for the common or device form comes later and is not part of this.

## Decision

1. **Views.** The card opens with a menu:
    - **Raw:** select and expand only. The report holds selection and expansion entries.
    - **Common** (the default): as ADR-0032, the chain run with the "No radio" profile.
    - **One entry per recipe target** (`Radio: <target label>`): the chain run with that
      target's device profile, then the device fit (ADR-0029), then the target's `prepare`
      (point 2). The report adds the fit's and `prepare`'s entries.

    Every view is shown in the same tables (zones, channels, talkgroups, RX group lists,
    scan lists, report), so the views can be compared row for row. Every view opens with
    its sections collapsed, the raw view's single zone too, so switching views starts from
    the same overview (owner, 2026-12-15).

2. **`TargetPlugin.prepare(ir, ctx): CodeplugIR`.** A new plugin API method, defaulting to
   no change. It returns the codeplug as the target writes it: the format's names
   (ADR-0043), plus the zones and talkgroups the format adds (CPEditor's `Other` zones,
   the AnyTone CPS's `Local` talkgroup). It reports each change as before. `write` applies
   it itself, so a generation writes exactly what the radio view shows. The work that
   needs the streamed contacts stays in `write`, such as naming CPEditor's private
   contacts.

    `prepare` gets neither the target's settings nor its files. So a DB25-D base codeplug
    that hasn't been uploaded doesn't block the view. A shared recipe's view never reads its
    owner's uploads (ADR-0039).

3. **What a radio's view does not show:** values in the format's own terms, such as CPS
   power names or tone spellings, and the contacts list. Those stay in the generated files,
   and the `POWER_MAPPED` entries are reported only on generation.
4. **Requests.** The card and `GET /api/recipes/{id}/codeplug` take `?view=` with `raw`,
   `common` or a recipe target's `plugin/profile`. A view the recipe lacks is a 404. The
   card's reload when the chain changes keeps the chosen view. A Bruno request is added for
   a radio's view.

## Consequences

- The owner can check a radio's names, zone splits and cuts before generating, with no
  ZIP to unpack.
- Each view builds the codeplug again from the pool, as ADR-0032 does. A radio's view also
  runs the fit, so it is a little slower.
- Target plugins gain a method. Existing targets keep working through the default. The
  three CPS targets moved their naming into it.
- An editor over the common or a radio's view (owner's CHIRP-like idea), and showing a
  finished generation's codeplug on its page, are in the backlog (PLAN.md §12.1).

## Alternatives considered

- **Show the target's actual files** (CSV as tables, YAML or JSON as text) for the radio
  view. That is the most faithful view, but it is the ZIP again: one layout per format, and
  no row-for-row comparison with the common view. CPEditor's output is also a whole base
  codeplug.
- **Store the IR of each generation and show it on the Generations page:** useful, and in
  the backlog. It answers "what did I generate?", not "what would I generate?", which the
  owner preferred.
- **Separate tabs or cards per view:** more page, and every view would build on load. The
  menu builds only the chosen one.
