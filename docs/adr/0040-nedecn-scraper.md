# ADR-0040: The NEDECN scraper

- Status: accepted (2026-12-13)
- Date: 2026-12-13

## Context

M7 adds the first scraper (§5, §12). The owner chose the New England Digital Emergency
Communications Network (NEDECN, nedecn.org): about 100 DMR repeaters in New England, each
with a timeslot and talkgroup plan, on a network the RadioID and BrandMeister feeds do not
cover. The site is a WordPress site with no API.

Checked on 2026-12-13:

- `robots.txt` has no `Disallow` rules and sets no content signals, which by its own text
  neither grants nor restricts collection. The site publishes no other terms of use.
- `/home/repeaters/` holds one table per state with columns Call Sign, Location, State,
  Frequency (output, with `+` or `-` for the offset direction), Color Code, Digital ID and
  Network, and the site's menu links one page per repeater.
- A repeater's page gives Callsign, Frequency, Offset (such as `-5.000`), ColorCode, the
  network, the city and state, and its plan as lines like
  `Time Slot #1 – Group Call 3172 = Northeast`, with `*` marking talkgroups that need PTT
  activation. It also names the trustee and an e-mail address.
- RepeaterBook's API access has not been applied for (§12.3), so it stays a later step.

## Decision

- **A source plugin, `source-nedecn`.** A shared feed (`PERSIST`, no owner) like the
  RadioID repeaters feed: admins create it, it runs on a schedule (default weekly) and its
  records go into the shared pool, where the merge matches them with other sources'
  records of the same repeater by frequency.
- **What it reads.** The repeaters index for each repeater's callsign, city, state, output
  frequency, offset direction, color code, DMR ID and network (`NEDECN`), and the pages
  linked from the site's menu for each repeater's offset and plan. A repeater's page is
  matched to its index row by callsign and city. Each plan line becomes one talkgroup
  assignment on its timeslot, `DYNAMIC` when marked `*` and `STATIC` otherwise, and its
  name names the talkgroup. Talkgroup numbers are left as the page gives them, on the
  `NEDECN` network.
- **What it never keeps.** Trustee names and e-mail addresses, and anything else on the
  pages that is not a repeater's radio settings or plan.
- **Polite fetching.** All requests go through the application's `SourceHttp`, with its
  User-Agent naming the project. Each run reads `robots.txt` first and stops, failing, if
  it disallows the pages for our agent or for `*`. Pages are fetched one at a time with a
  pause between them (`pause` parameter, default 2 s), so a run of about 100 pages takes a
  few minutes and happens once a week.
- **Parsed with jsoup.** jsoup is added as a dependency of this plugin only. Parsing works
  from the table's header names and the page's labels rather than positions, so small
  layout changes do not shift columns.
- **When the site changes.** A run that cannot find the index table, or finds no rows in it,
  fails: the pool keeps the last good records and the source's health shows the failure.
  A repeater page that cannot be fetched or parsed is a run warning, and that repeater
  keeps the index's values without a plan.
- **Credit.** The plugin's description and the source page name NEDECN and link nedecn.org.
- **Tests** use hand-written pages in the site's structure with made-up callsigns, not
  copies of the site's pages.

## Consequences

- The pool gains NEDECN's New England repeaters and their plans; where RadioID lists the
  same repeater, the merge keeps both records as provenance.
- A layout change on the site fails the run instead of filling the pool with partial data,
  and needs a plugin change.
- Weekly runs of about 100 small pages are a light load on a club's site.

## Alternatives considered

- **Only the index table.** One request, but no talkgroup plans, which are the reason to
  read this site.
- **Asking NEDECN for a data file.** Better for both sides if they offer one; worth asking,
  but nothing to build against today.
- **RepeaterBook first.** Its API needs approval that has not been applied for.

## Amendment for step 7a (accepted, 2026-12-13)

Building 7a against the live site showed two things the decision above did not foresee:

- **Two page layouts.** Older repeater pages use labelled lines (`Callsign: …`,
  `Time Slot #1 – Group Call 3172 = Northeast`, `*` for PTT). Newer ones use a two-column
  settings table and, under a `Timeslot 1 Talkgroups` heading for each timeslot, a table of
  Talkgroup ID, Link Status (`Full-Time` or `PTT`) and Description. The parser reads both;
  `PTT` is `DYNAMIC` as `*` is.
- **Matching a page to its row by callsign and output frequency**, not callsign and city:
  one trustee holds several repeaters, and the page's place line is not always the index's
  Location. A page without a frequency still matches when its callsign is the only one of
  its kind.

Also: a new feed of this plugin starts on a weekly schedule (Sunday 04:30) through a new
`SourcePlugin.defaultSchedule`, which other plugins leave null for the application's default.
