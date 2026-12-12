# ADR-0026: Scheduled feeds, shared sources and the first two feeds

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context

M3 brings the first online feeds: BrandMeister's talkgroups and RadioID's repeaters
(PLAN.md §12, M3). Until now every source was a private upload (ADR-0019); `SourceHttp`
throws, `source.schedule` is unused, and shared sources (`owner_id` null) cannot be
created. The plan already fixes some rules: admins manage shared sources and schedules
(§3), a feed run that misses a record only retires it after
`dmr.catalog.retire-after-runs` misses (§6.2, ADR-0012), private records replace the
shared ones they match at selection (§6.2), every outside call sends the app's
User-Agent (§7), and one instance runs the schedules (§10).

Research (2026-12-11, read-only requests with a generic User-Agent):

- **RadioID repeaters:** `https://radioid.net/static/rptrs.json`, 6 MB, public, no key,
  refreshed daily at about 05:00 UTC; no published terms. `{"rptrs": [...]}`, 11,367 DMR
  repeaters (4,998 in the United States). Each has `id`, `callsign`, `city`, `state`
  (full name, e.g. `Vermont`), `country` (e.g. `United States`), `frequency` and `offset`
  (MHz text), `color_code`, `ts_linked`, `ipsc_network` (free text: `BM`, `Brandmeister`,
  `BrandMeister`, `DMR-plus`, ...), `trustee`, `status` and `talkgroups`
  (`talkgroup`, `timeslot`); no coordinates. The talkgroups are the repeater's static
  BrandMeister talkgroups: for one sampled repeater they match
  `api.brandmeister.network/v2/device/<id>/talkgroup` exactly. Timed and dynamic
  talkgroups (and TG 9) are not in them.
- **BrandMeister:** `https://api.brandmeister.network/v2/talkgroup` returns every
  talkgroup's name (`{"91": "Worldwide", ...}`, 1,852 entries) with no key. Per-device
  calls exist but would mean one request per repeater.
- **RadioID's** CSV variant of the repeater list does not exist (404).

## Decision

1. **Feeds use `SourceHttp`.** The core implements it with one shared HTTP client: the
   §7 User-Agent (the same one the contact cache sends), connect and read timeouts, and
   no retry within a run: a `429` or `5xx` fails the run with the reason, and the next
   scheduled run tries again. A plugin
   calls `ctx.http`; it never opens its own connection.
2. **Shared sources are admin-only.** Admins create, edit, run, disable and delete them;
   operators see them and their run history, read-only. A source is shared when created
   with "Shared" ticked, which only admins see. Upload sources stay private.
3. **Runs.** A feed source runs on its schedule, or now with "Run now" (trigger `MANUAL`).
   One run per source at a time; a second request while one runs is refused. Runs use the
   existing merge (ADR-0019) with the feed rule for misses (retire after
   `retire-after-runs`).
4. **Schedules** are Spring cron expressions in `source.schedule` (null = manual only),
   checked when saved; a new feed source gets `0 0 6 * * *` in UTC, an hour after
   RadioID's refresh. One scheduler in the app, one instance (§10); a run missed while
   the app was down is not made up.
5. **Run history.** Each source's page lists its runs with trigger, who started it,
   counts and warnings, as for uploads; the dashboard shows the last run of each shared
   source. The ingest health stays `UP` while the pool serves, listing in its details each
   shared source whose last scheduled run failed.
6. **`source-brandmeister-talkgroups`** stores every BrandMeister talkgroup with its name
   (network `BrandMeister`). It has no settings.
7. **`source-radioid-repeaters`** reads `rptrs.json` and keeps the repeaters in its
   **Countries** setting (default `United States`, owner 2026-12-11) and optional
   **Regions**. `tx = frequency + offset`; the network is normalized (ADR-0027);
   `talkgroups` become the repeater's static plan, by timeslot; `trustee` and `ts_linked`
   are not stored. The native key is RadioID's `id`. Credit: the source's page links to
   RadioID.net.
8. **Priority.** A new shared source gets priority 0. Private records already replace
   the shared ones they match (§6.2), so the owner's own imports win over feeds.

## Consequences

- The pool gains about 5,000 shared US repeaters, with BrandMeister static plans for
  about 2,000; repeaters on other networks arrive without talkgroups and are left out of
  DMR channels until a plan is added (ADR-0013).
- RadioID gives no coordinates, so shared and private records of one repeater merge only
  by frequencies and callsign; a private record without a callsign stays separate (and
  replaces nothing).
- BrandMeister's static plans omit timed and dynamic talkgroups, so a feed plan is
  thinner than a hand-made one; the owner's own plan wins where both exist.
- A feed outage keeps the last good data; three missed runs retire a record.
- RadioID publishes no terms for the repeater list. If it asks, the feed is removed.

## Alternatives considered

- **BrandMeister per-device calls for plans:** exact, but one request per repeater
  (thousands a day). RadioID's file already carries the same static plans.
- **Store the whole world:** simple, but most of it is never used; the Countries setting
  widens it when needed (owner chose countries).
- **Operators create shared sources:** against §3's roles.
- **Quartz or ShedLock:** unnecessary for one instance (§10).

## Amendments

- 2026-12-12, step 3b (implementation; no decision changes):
  - **Which sources are feeds:** a stored (`PERSIST`) source plugin without an upload
    parameter. Feed kinds are offered to admins only and always create a shared source,
    so the form has no separate "Shared" box: choosing a feed kind is that choice. Upload
    kinds always create private sources.
  - **`SourceHttp`** returns only 2xx answers. Any other status, a timeout, or a service
    that cannot be reached throws `SourceHttpException` (in `plugin-api`), and the run fails
    with its message, for example "… is limiting requests (HTTP 429; retry after 120)".
    Redirects are followed, except on requests that carry an `Authorization` header.
    Timeouts: `dmr.ingest.connect-timeout` (10 s) and `read-timeout` (2 min).
  - **Schedules** are checked when saved: a Spring cron expression (six fields) whose next
    50 runs are at least `dmr.ingest.min-schedule-interval` apart (1 hour), so a typo such as
    `* * * * * *` cannot hammer a public service. `enabled` is shown as "Run on this
    schedule": off stops scheduled runs, and "Run now" still works.
  - **Runs** of feeds work in the background on a two-thread scheduler; the run history
    polls every two seconds while one is going. "One run per source at a time" also covers
    uploads, and deleting a source while it runs is refused (HTTP 409).
  - **Health** details add `scheduledFeeds` and `failedFeeds` (the shared sources whose
    latest scheduled run failed); the status stays `UP`.
  - **Bruno** gains Run Source Now and Update Source Schedule, which log in as the local
    `admin`; `bootstrap.sh` now copies `LOCAL_ADMIN_PASSWORD` into the collection's `.env`.
- 2026-12-12, step 3c (implementation; no decision changes):
  - `source-brandmeister-talkgroups` reads `https://api.brandmeister.network/v2/talkgroup`
    (`dmr.plugins.source-brandmeister-talkgroups.url`) with `Accept: application/json`. A
    key that is not a talkgroup number is left out with a warning; an empty name is stored
    as none; names are cut to 200 characters. An answer that is not a JSON object, or an
    empty one, fails the run.
  - A re-run updates names in place (one shared row per network and number). Talkgroups
    the list stops naming are kept: repeater plans may still use them.
  - A source's page shows its plugin's credit, here "Talkgroups from BrandMeister" linking
    to brandmeister.network (RadioID's follows in 3d).
- 2026-12-12, step 3d (implementation; no decision changes):
  - `source-radioid-repeaters` reads `https://radioid.net/static/rptrs.json`
    (`dmr.plugins.source-radioid-repeaters.url`). Its **Countries** (default
    `United States`) and **Regions** settings take codes or names, compared after
    normalizing both sides (ADR-0027).
  - RadioID's oddities: the offset is read in its spellings (`+5.000`, `-7.6`, `-.6`,
    `-0,600`, `+600khz`, `+5 MHz`); a value over 50 MHz is the input frequency itself. A
    repeater without a usable frequency, offset or color code (0 to 15) is left out with a
    warning, since a DMR repeater needs its color code. Network text longer than 40
    characters is a description, not a network, and is stored as none.
  - Names follow the CPEditor import: `<city> <band> DMR`, such as `Hartford UHF DMR`.
  - Static talkgroups become the plan on the repeater's own network. On BrandMeister they
    join the talkgroups the BrandMeister feed names, by number, whichever feed runs first;
    on other networks (NEDECN, DMR-MARC, …) RadioID's description names the talkgroup.
    A repeater with no network gets no plan.
  - Real run (2026-12-12, on a copy of the dev database): 4,971 US repeaters, 3,303
    talkgroups and 12,697 plan entries in a few seconds, with 29 warnings for broken
    entries; a `VT` recipe over all sources then selected 21 repeaters from RadioID beside
    the owner's 11 (which have no callsigns, so they do not merge).
