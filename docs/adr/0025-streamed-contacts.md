# ADR-0025: Streamed contacts from RadioID into the qdmr call-sign database

- Status: accepted (2026-12-11)
- Date: 2026-12-11

## Context

M2 puts the DMR user list on the radio without ever storing it in the database (ADR-0003,
ADR-0015). ADR-0015 left two questions for research at the start of M2: the format of
qdmr's call-sign database file, and whether qdmr supports a call-sign database on the
DM-32UV. The plugin API's `ContactSourcePlugin` (§5.5) also leaves open who downloads
and caches the file.

Research (2026-12-11, qdmr v0.15.1 sources and RadioID's download server):

- **qdmr's format** (`lib/userdatabase.cc`) is RadioID's own `users.json`:
  `{"users": [{"id", "callsign", "fname", "surname", "city", "state", "country",
"remarks"}]}`; other keys are ignored. `dmrconf write-db --database=<file>` loads it;
  `--id=<prefixes>` keeps the entries nearest those DMR ID prefixes when the radio cannot
  hold them all, and `--limit=<n>` caps the count.
- **The DM-32UV** has a call-sign database in qdmr 0.15.1 (`lib/dm32uv_callsigndb.cc`):
  up to **50,000** entries; name, city, province, country and remark are cut to 16
  characters, the callsign to 8.
- **RadioID** publishes both files publicly, with no key, refreshed daily at about 05:00
  UTC: `https://radioid.net/static/users.json` (86 MB) and
  `https://radioid.net/static/user.csv` (17 MB, columns `RADIO_ID, CALLSIGN, FIRST_NAME,
LAST_NAME, CITY, STATE, COUNTRY`).

## Decision

1. **The CSV is the cached download.** It is a fifth of the JSON's size and holds every
   field the call-sign database uses (only `remarks` is missing, which RadioID leaves
   empty). It is read line by line, so memory does not grow with the file.
2. **The `contacts` feature owns the cache** (ADR-0003): one file on the
   `contacts-cache` volume, `dmr.contacts.cache-ttl` (default 6 h), one download at a time
   with others waiting, a stale file used with a `CONTACTS_STALE` warning when a download
   fails, and a `CONTACTS_UNAVAILABLE` error when there is no file at all.
3. **The contact plugin only parses.** `ContactSourcePlugin` changes from
   `stream(filter)` to a declared download (`url`, file name) plus
   `read(input: InputStream, filter: ContactFilter): Sequence<PrivateContact>`. The core
   fetches and caches; the plugin turns bytes into contacts. The first plugin is
   `source-radioid-contacts`.
4. **Filters** are applied while reading: countries and regions (trimmed, case ignored,
   as written by RadioID, e.g. `United States`, `Vermont`), then a limit. Rows without a
   valid DMR ID or callsign are skipped and counted.
5. **Recipes choose contacts.** The spec gets a `contacts` section: off by default; when
   on, the countries, regions and limit. The limit is capped by the device profile's
   `maxContacts`; the cut is a `CONTACTS_CAPPED` warning. Contacts are taken in the
   file's order (by DMR ID), so a cap keeps the lowest IDs.
6. **The qdmr target** writes the contacts it receives to `callsign-db.json` in the ZIP,
   in the format above (`fname` from the first name, `surname` from the last), streamed
   entry by entry, plus `README.txt` with the command:
   `dmrconf write-db --radio=<radio> --database=callsign-db.json`. A DM-32UV device
   profile (`maxContacts` 50,000) joins the generic one.
7. **User-Agent.** Every outside download sends
   `dmr-codeplug-generator/<version> (+<contact URL>)`, the contact URL from
   `dmr.contacts.contact-url` (default the project's repository URL). No personal address
   is sent (owner, 2026-12-11).
8. **Memory.** A test generates from a 300,000-row contact file in a JVM limited to a
   fixed heap and must finish; nothing holds the whole list in memory.

## Consequences

- Contacts reach the DM-32UV the way qdmr intends, and the codeplug YAML stays small.
- A changed plugin interface: nothing implements `ContactSourcePlugin` yet, so no plugin
  breaks.
- Country and region filters must use RadioID's spelling until regions are normalized
  (M3).
- A recipe with contacts needs RadioID reachable, or a cached file, at generation time.

## Alternatives considered

- Caching `users.json`: five times the size for no extra field qdmr uses.
- Letting each contact plugin download for itself: every plugin would repeat the cache,
  locking and stale-file rules of ADR-0003.
- Leaving the choice of entries to `dmrconf --id`: the file would hold the whole world
  (300,000+ entries) when the radio keeps 50,000; filtering in the recipe keeps the ZIP
  small and the choice visible in the report.

## Amendments

- 2026-12-11, step 2a: `ContactSourcePlugin` declares its download as `ContactDownload`
  (URL and cache file name) and reads the cached file with
  `read(input, filter, skipped)`; `skipped` receives a reason for each unreadable row, and
  the run's report gets one `CONTACTS_SKIPPED` entry with the count and a few examples.
  The cache keeps one file per source, replaced by an atomic move after a complete
  download; a failed download with a cached file adds `CONTACTS_STALE`, and with none the
  list is unavailable. `GET /api/contacts/cache` shows each source's cache and never starts
  a download.
- 2026-12-11, step 2b:
  - **qdmr names.** `PrivateContact` has one name, so `callsign-db.json` puts it in `fname`
    and leaves `surname` empty; qdmr shows the two joined, so the radio shows the same.
  - **Files.** `callsign-db.json` and `README.txt` are written only when at least one
    contact matches; the README names the radio for dmrconf (`--radio=dm32uv`) when the
    profile is one radio, and `<radio>` for the generic profile.
  - **Report.** `CONTACTS_CAPPED` (warning) only when the radio's maximum cut the list; a
    cut by the recipe's own limit is what was asked for. `CONTACTS_NONE` (warning) when the
    section is on and nothing matches. With no cached list and no working download the
    generation fails with the reason, standing in for `CONTACTS_UNAVAILABLE`.
  - **Memory.** Generation writes the target's files to a staging folder beside the ZIP
    instead of memory, so the call-sign database is never held whole.
  - **DM-32UV profile** (`dm32uv`), limits from qdmr 0.15.1: 4,000 channels, 16-character
    channel names, 800 talkgroups with 16-character names, 32 talkgroups per group list,
    50,000 contacts. Only the contact limit is applied before M4.

