# ADR-0032: A neutral codeplug preview on the recipe page

- Status: accepted (2026-12-13); extended by ADR-0044
- Date: 2026-12-13

## Context

The recipe page counts what a recipe selects from the pool: repeaters, simplex channels
and talkgroups. Expansion into channels and the transform chain run only inside a
generation, so the owner cannot see the zones, channels, names and scan lists a recipe
makes until they generate it and open the codeplug in a radio's tool. The owner asked to
see that codeplug on the recipe page, in a form that belongs to no radio, below the
Generations card (owner, 2026-12-13). A view fitted to one radio was offered and left for
later (owner, 2026-12-13).

## Decision

1. **What it shows.** The preview is the codeplug a generation makes before the fit to a
   device (PLAN.md §5.1): select, expand, then the recipe's transform chain. It does not
   fit, so names are not shortened and zones are not split, and no target writes
   anything. Transforms get a device profile named "No radio" with no limits
   (`DeviceLimits.NONE`), so a transform that fits to the device (such as Names) leaves
   names whole.
2. **One pipeline.** A `CodeplugBuilder` in the `generation` feature runs select, expand
   and the transform chain. Both a generation and the preview call it, with the target's
   profile or the "No radio" one, so the two cannot drift apart.
3. **No profile needed.** Expansion puts the radio settings (callsign, DMR ID) into the
   IR. The preview never shows or writes them, so it builds the codeplug with fixed
   placeholder settings. A viewer without a callsign or DMR ID can still preview.
4. **Nothing stored.** The preview is built on each request from the pool as it is now,
   like the selection counts. Each request builds it again, which takes about as long as
   a generation's first three steps.
5. **On the page.** A Codeplug card below Generations loads by htmx when the page loads.
   It shows:
    - the counts;
    - each zone as a collapsed section with its channels (name, receive and transmit MHz,
      mode, color code and timeslot or tones, talkgroup or RX group list, power, scan
      list);
    - channels in no zone;
    - the talkgroups, the RX group lists and the scan lists;
    - the report entries from selection, expansion and the transforms, at most 200 per
      code as on the report page.

    It reloads when the Transforms card changes the chain: those responses send
    `HX-Trigger` with the card as the event's target. Saving the recipe form reloads the
    whole page already.

6. **A row budget.** The card lists at most `dmr.generation.preview-channel-rows`
   channels (default 2,000) across all zones. Zones past the budget show their name and
   channel count only, with a note saying so.
7. **DMR contacts.** When the recipe's contacts section is on, the card says how many
   contacts of the cached list match its countries and regions, and how many each of the
   recipe's radios gets: the smaller of the matches, the recipe's limit and the radio's
   maximum (owner, 2026-12-13). The count reads the cached file only. With no file it says
   the list is not downloaded yet, and it never starts the download, which stays with
   generation. `ContactsService` keeps each count by filter and by the file's time, so a
   reload reads the 17 MB list again only when the filter or the file changes.
8. **REST.** `GET /api/recipes/{id}/codeplug` returns the same preview as JSON: the
   channels, zones, scan lists, RX group lists and talkgroups, with every channel and
   no budget, plus the counts and the report entries. It leaves out the placeholder
   radio settings. With contacts on it includes the contact counts. The Bruno collection gets
   the request.

## Consequences

- The owner sees what a recipe makes, and what each transform did to it, before
  generating.
- A first contact count reads the whole cached list, about 0.3 s for RadioID's 17 MB
  file in QA; counts kept after that come back at once.
- A recipe that selects a whole country builds a large IR on each page view. The row
  budget keeps the page small, but the build still runs; a cache can come later if the
  owner finds it slow.
- What a radio gets can still differ from the preview, as the fit shortens names, splits
  zones and drops what does not fit. The generation report lists those changes.

## Alternatives considered

- **Preview per radio** (pick a target and fit to it): offered, and left for later by the
  owner.
- **Keep the last generation's IR and show it**: stale as soon as the pool or the recipe
  changes, and absent until the first generation.
- **Page the zones on the server**: each page would rebuild the IR. The row budget gives
  a single request and a bounded page.
