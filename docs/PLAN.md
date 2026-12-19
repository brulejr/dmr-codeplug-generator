# DMR Codeplug Generator: Project Plan

|            |                                                              |
| ---------- | ------------------------------------------------------------ |
| Project    | `dmr-codeplug-generator`                                     |
| Stage      | M1 in progress; M0 waits on the homelab login check (2026-12-11) |
| Created    | 2026-12-06                                                   |
| Stack      | Kotlin · Spring Boot 4 · htmx · Docker (see `docs/STACK.md`) |
| Repository | this repository (graduated 2026-12-07) |

## 1. Problem and goals

Building a DMR codeplug by hand means gathering repeaters, talkgroups and contacts
from several places, reconciling them, then re-keying them into each radio's CPS in
that CPS's own format and within that radio's limits. Doing it again for a second radio
model, or a trip to a new area, means doing it all again.

Goals:

1. **Ingest** DMR data from many sources (file imports, web scraping, online feeds)
   into one normalized, provenance-tracked data pool.
2. **Select and transform** that pool for a specific purpose and device: by area,
   network, mode, naming rules and zone layout, saved as a reusable _recipe_.
3. **Generate** a codeplug for several target CPS platforms from the same recipe, fitted
   to each device's limits, with clear warnings for anything dropped or truncated.
4. **Stream** the large DMR contacts list at generation time, filtered, without ever
   storing it.
5. **Extend** through plugins on the ingest, transform and output sides, so new
   sources and radios are added without touching the core.

The workflow (owner, 2026-12-11):

1. **Import** from one or more sources, as often as needed.
2. **Curate** the pool by hand: add missing callsigns, fix names and places, add or
   hide records. Edits are the user's own and survive re-imports.
3. **Assemble and check** for a device: a recipe selects and maps pool data, and the
   fit to the device's limits is reported before anything is written.
4. **Export** the device's files.

Steps 1 and 2 repeat to build up the pool; steps 3 and 4 run per device.

## 2. Users and roles

A multi-user web application for the owner and a few invited friends, hosted on the
owner's homelab (ADR-0004). Users log in through Authelia over OIDC (ADR-0005); the app
never stores passwords.

| Role                | Can                                                                                                                                  |
| ------------------- | ------------------------------------------------------------------------------------------------------------------------------------ |
| **Operator** (user) | keep a profile (callsign, DMR ID), upload private imports, build recipes, generate and download codeplugs, share recipes and imports |
| **Admin**           | everything above, plus manage shared sources and their schedules, enable/disable plugins, manage users                               |

Roles come from Authelia groups, mapped in `AccountDatafill`: membership of the
operator group is required to log in at all, and the admin group adds `ROLE_ADMIN`.
An account row is created on first login, keyed by the OIDC issuer and subject.

## 3. Scope

### In scope (v1)

- Repeaters (DMR and analog), simplex channels, talkgroups, per-repeater static
  talkgroup plans, digital contacts (streamed), zones, scan lists, RX group lists.
- Sources: file imports, at least two online feeds, one scraper.
- Targets, in this order (ADR-0006):
  1. qdmr YAML (covers the owner's Baofeng DM-32UV, through qdmr 0.14+)
  2. native CPS formats for the owner's radios that qdmr does not support:
     Radioddity GD-168 and Radioddity DB25-D (ADR-0030: the GD-168 through qdmr and its
     CPS's AnyTone CSV set, the DB25-D through CPEditor's `.json`), and the DM-32UV's own
     CPS CSV set
  3. later, unvalidated by the owner: AnyTone D878UV/D578UV CPS CSV, OpenGD77 CPS CSV
- Download as a ZIP of CPS import files plus a generation report.

### Out of scope (for now)

- Writing directly to radios over USB (users import into their CPS, or use
  qdmr/dmrconf, which already do this).
- Reading binary vendor codeplug files (`.rdt`, `.img`).
- Mobile app; offline desktop app.
- Firmware management.
- Public sign-up (ADR-0004).

## 4. Domain model

Two layers: the **pool** (normalized data from sources, in Postgres, §6) and the
**codeplug IR** (vendor-neutral intermediate representation of one generated
codeplug, in memory, §5.5).

```mermaid
classDiagram
  direction LR
  class Source { id; pluginId; storagePolicy; schedule; owner; priority }
  class SourceRun { startedAt; status; counts; warnings }
  class Repeater { callsign; rxHz; txHz; colorCode; lat; lon; network; status }
  class Talkgroup { number; name; network; category }
  class TalkgroupAssignment { timeslot; static/dynamic }
  class SimplexChannel { name; freqHz; mode; tone }
  class Recipe { name; owner; spec(selection, expansion, transforms[]); target; deviceProfile }
  class GenerationRun { recipe; startedAt; status; artifact; report }
  Source "1" --> "*" SourceRun
  SourceRun "1" --> "*" Repeater : provenance
  Repeater "1" --> "*" TalkgroupAssignment
  TalkgroupAssignment "*" --> "1" Talkgroup
  Recipe "1" --> "*" GenerationRun
```

Every pool record carries **provenance** (source, run, source-native key) so that
merges are explainable and a re-ingest updates rather than duplicates.

### 4.1 Units and representations

These hold everywhere: database, plugin API, IR. They are converted only at the edges
(CSV columns in MHz, UI display).

| Quantity        | Representation                                                                                                         |
| --------------- | ---------------------------------------------------------------------------------------------------------------------- |
| Frequency       | `Long` hertz (`BIGINT` in SQL). Never floating point MHz. Always from the radio's point of view: `rx` is what the radio receives (a repeater's output), `tx` what it transmits (ADR-0012) |
| CTCSS tone      | `Int` tenths of a hertz (`1000` = 100.0 Hz); in SQL one text column per tone, `C1000` (ADR-0012)                       |
| DCS code        | octal code as `Int` (`23` = D023) plus `inverted: Boolean`; in SQL `D023N` or `D023I`                                  |
| Color code      | `Int` 0–15                                                                                                             |
| Timeslot        | enum `TS1`, `TS2`                                                                                                      |
| DMR ID          | `Int` (fits 24 bits)                                                                                                   |
| Location        | WGS84 `Double` latitude and longitude, nullable together                                                               |
| Time            | `Instant`, `TIMESTAMPTZ`, UTC; displayed in the browser's zone                                                         |
| Country, region | ISO 3166-1 alpha-2 country; region (state/province) as free text from the source, normalized to ISO 3166-2 where known |

## 5. Architecture

### 5.1 Pipeline

```mermaid
flowchart LR
  subgraph Ingest
    S1[Import plugins] --> N
    S2[Feed plugins] --> N
    S3[Scrape plugins] --> N
    N[Normalize + merge] --> P[(Pool: Postgres)]
  end
  subgraph Generate["Generate (per recipe)"]
    P --> SEL[Select]
    L[Live sources: CACHE_TTL] --> SEL
    SEL --> CS[Candidate set]
    CS --> EXP[Expand]
    EXP --> IR[Codeplug IR]
    IR --> T[Transform chain]
    T --> CE[Common edits]
    CE --> FIT[Fit to device profile]
    FIT --> RE[Radio edits + fit again]
    RE --> W[Target writer plugin]
    C[Contact stream] --> W
    W --> Z[ZIP + report]
  end
```

Plugins sit at three points: **sources** (ingest), **transforms** (middle) and
**targets** (output). Contacts are a specialised source that is only ever streamed
straight into the target writer.

Selection and expansion are core steps, not plugins (ADR-0011). **Select** filters the
pool by the recipe's selection (sources, country and region, radius, networks, modes)
and produces a _candidate set_: repeaters and simplex channels with their location,
network and talkgroup plan. **Expand** turns candidates into IR channels, talkgroups
and RX group lists (M1 rules in ADR-0013). Transforms then work on the IR. The owner's
hand edits from the codeplug editor are replayed after them: the recipe's common edits
before the fit, and each radio's own after it (ADR-0045, M10).

### 5.2 Source storage policy

Not every source may, or should, be stored. Each source plugin declares one policy
(ADR-0002):

| Policy        | Meaning                                                                  | Examples                                                         |
| ------------- | ------------------------------------------------------------------------ | ---------------------------------------------------------------- |
| `PERSIST`     | ingested on a schedule into the pool                                     | BrandMeister talkgroups, user CSV imports, scraped club TG plans |
| `CACHE_TTL`   | fetched on demand, held in a short-lived cache, never in the pool tables | RepeaterBook                                                     |
| `STREAM_ONLY` | fetched during a generation, consumed once, discarded                    | RadioID contacts list                                            |

The RadioID contacts download may be kept as a raw file on a cache volume for a few
hours so that several generations share one download (ADR-0003). It never enters
Postgres.

### 5.3 Feature packages (application, root `src/`)

Per `CONVENTIONS.md`, each feature has its own `@Configuration`, `*Datafill`,
`*Service`, `*Controller`, `*HealthIndicator`, `*InfoContributor`. Features with screens
also have a `*ViewController` (`@Controller`) for their htmx views. Packages live under
`io.brulejr`; configuration lives under `dmr.*` (the sample `home` feature's `app.home`
prefix goes away with it in M0).

| Feature package | Responsibility                                                  | Datafill prefix  |
| --------------- | --------------------------------------------------------------- | ---------------- |
| `account`       | accounts from OIDC, roles, operator profile (callsign, DMR ID)  | `dmr.account`    |
| `plugin`        | plugin registry, descriptors, parameter schemas, enable/disable | `dmr.plugin`     |
| `ingest`        | runs source plugins on schedule or upload, records `SourceRun`s | `dmr.ingest`     |
| `catalog`       | the pool: normalize, merge/dedupe, query, provenance            | `dmr.catalog`    |
| `contacts`      | streaming contact access, filters, transient file cache         | `dmr.contacts`   |
| `recipe`        | user recipes: selection, transform chain, target + device       | `dmr.recipe`     |
| `device`        | device profiles (limits, capabilities) contributed by targets   | `dmr.device`     |
| `generation`    | pipeline orchestration, fit-to-device, artifacts, reports       | `dmr.generation` |
| `dashboard`     | the start page: a view over the pool, sources and plugins (view only, ADR-0020) | none |

Cross-cutting packages (not features): `security` (login modes, ADR-0017), `web`
(page context for the layout, error pages), `observability`.

Every plugin also follows the conventions: it is its own feature package with its own
`@Configuration`, `*Datafill`, `*HealthIndicator` (e.g. "feed reachable, last run OK")
and `*InfoContributor` (plugin id, version, capabilities).

### 5.4 Gradle modules

The application stays in the root project's `src/`, as `STACK.md` prescribes and the
scaffold already has it; `plugin-api` and the plugins are subprojects (ADR-0007).

```
dmr-codeplug-generator/
├── src/                     # Spring Boot application, feature packages above
├── build-logic/             # convention plugins: dmr.kotlin-conventions, dmr.spring-conventions
├── plugin-api/              # interfaces + IR + descriptors; Kotlin stdlib only (checked)
└── plugins/
    ├── source-csv-import/
    ├── source-radioid/      # contacts (STREAM_ONLY) + repeaters
    ├── source-brandmeister/
    ├── source-repeaterbook/ # after API approval
    ├── transform-core/      # radius, network, naming, zone builder, TG expansion
    ├── target-qdmr/
    ├── target-dm32uv-cps/   # DM-32UV CPS CSV set (ADR-0030)
    ├── target-anytone-cps/  # GD-168 CPS CSV set and .LST
    └── target-cpeditor/     # DB25-D CPEditor .json from a base file
```

| Thing                     | Convention                                                                |
| ------------------------- | ------------------------------------------------------------------------- |
| Plugin id                 | the module name, e.g. `target-qdmr`                                       |
| Plugin package            | `io.brulejr.plugins.<kind>.<name>`, e.g. `io.brulejr.plugins.target.qdmr` |
| Plugin API package        | `io.brulejr.pluginapi` (not `io.brulejr.plugin`, which is the feature)    |
| Enable flag               | `dmr.plugins.<id>.enabled` (`@ConditionalOnProperty`, default `true`)     |
| Plugin Datafill prefix    | `dmr.plugins.<id>`                                                        |
| `plugin-api` dependencies | Kotlin stdlib only; no Spring                                             |
| Plugin dependencies       | `plugin-api`, Spring Boot autoconfigure/actuator; never the app           |

### 5.5 Plugin API

```kotlin
interface Plugin {
    val descriptor: PluginDescriptor
}

interface SourcePlugin : Plugin {
    val storagePolicy: StoragePolicy
    fun fetch(ctx: SourceContext): SourceBatch // repeaters, talkgroups, assignments, channels
}

interface ContactSourcePlugin : Plugin {
    fun stream(filter: ContactFilter): Sequence<PrivateContact>
}

interface TransformPlugin : Plugin {
    fun apply(input: CodeplugIR, params: ParameterValues, ctx: TransformContext): CodeplugIR
}

interface TargetPlugin : Plugin {
    val deviceProfiles: List<DeviceProfile>
    fun prepare(ir: CodeplugIR, ctx: TargetContext): CodeplugIR = ir   // names as written (ADR-0044)
    fun write(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink,
              ctx: TargetContext): WriteReport   // ctx: params, device profile, report sink
}
```

Packages under `io.brulejr.pluginapi` (ADR-0018): `parameter`, `radio` (tones, positions,
enums), `candidate`, `ir`, `source`, `transform`, `target`, `report`, plus `StableIds`.

`SourceContext` carries the source's parameter values, the uploaded file (for
imports), the last successful run's time, a `SourceHttp` client and a `warn(...)` sink.
A `SourceBatch` holds plain records (`SourceRepeater`, `SourceTalkgroup`, ...) each
with its `nativeKey`; the `catalog` feature, not the plugin, does merging.

Supporting types (ADR-0014):

- `SourceHttp`: a small GET interface the app implements on `java.net.http.HttpClient`,
  applying the User-Agent, back-off, `Retry-After` and redirect rules of §7, so no
  plugin can bypass them.
- `ReportEntry`, `Severity` and `ReportSink`: one report format for transforms, targets
  and the core (§5.7). `WriteReport` is a target's files and counts; its entries go
  through the sink (ADR-0018).
- `ArtifactSink`: `fun file(name: String): OutputStream`; the core zips the files.
- `TransformContext`: the device profile, the report sink, and `candidate(id)`, which
  returns the candidate a channel came from (ADR-0011), so transforms can read city,
  network or location that the IR does not carry.
- `CandidateSet`, `CandidateRepeater`, `CandidateSimplex`: the output of selection.

Plugins may use libraries declared in the version catalog; `plugin-api` may not.

**Descriptor and parameter schema:**

```kotlin
data class PluginDescriptor(
    val id: String,                 // module name
    val version: String,
    val kind: PluginKind,           // SOURCE, CONTACT_SOURCE, TRANSFORM, TARGET
    val name: String,
    val description: String,
    val parameters: List<ParameterSpec>,
    val terms: SourceTerms? = null, // terms-of-use URL, required attribution text/link
)

data class ParameterSpec(
    val key: String, val label: String, val type: ParameterType,
    val required: Boolean = false, val default: String? = null, val help: String? = null,
)

sealed interface ParameterType {
    data class Text(val maxLength: Int? = null, val pattern: String? = null, val lines: Int = 1) : ParameterType  // lines > 1: a textarea (ADR-0049)
    data class Integer(val min: Long? = null, val max: Long? = null) : ParameterType
    data class Decimal(val min: Double? = null, val max: Double? = null) : ParameterType
    data object Bool : ParameterType
    data class Choice(val options: List<Option>, val multiple: Boolean = false) : ParameterType
    data object GeoPoint : ParameterType               // lat,lon
    data class Distance(val maxKm: Double) : ParameterType
    data class Upload(val accept: List<String>) : ParameterType  // imports only
}
```

Values travel as text (a string map), and the `plugin` feature reads them against the
specs into a typed `ParameterValues`, reporting every error at once (rules in ADR-0018).
A plugin may also check its values together, `Plugin.check(params)` returning messages by
key, called once the specs' own checks pass (ADR-0049). Secrets such as API tokens are never parameters: they live in
the plugin's `*Datafill` from the environment (§8). The UI renders every plugin's form
from its specs, with no per-plugin UI code.

**Codeplug IR** (in `plugin-api`, immutable, built per generation, never persisted).
Elements refer to each other by stable string ids, not object references, so a
transform can rebuild one list without rewiring the others, and the same input gives
the same ids (small data change, small codeplug diff).

```kotlin
data class CodeplugIR(
    val settings: RadioSettings,
    val channels: List<Channel>,
    val zones: List<Zone>,
    val scanLists: List<ScanList>,
    val rxGroupLists: List<RxGroupList>,
    val talkgroups: List<TalkgroupContact>,
)
data class RadioSettings(val callsign: String, val dmrId: Int, val introLines: List<String>)

sealed interface Channel {
    val id: String; val name: String; val rxHz: Long; val txHz: Long
    val power: Power; val scanListId: String?; val provenance: Provenance?
}
data class DigitalChannel(/* common fields */, val colorCode: Int, val timeslot: Timeslot,
    val txTalkgroupId: String?, val rxGroupListId: String?) : Channel
data class AnalogChannel(/* common fields */, val bandwidth: Bandwidth,
    val rxTone: Tone?, val txTone: Tone?) : Channel

sealed interface Tone {
    data class Ctcss(val deciHz: Int) : Tone
    data class Dcs(val code: Int, val inverted: Boolean) : Tone
}
data class Zone(val id: String, val name: String, val channelIds: List<String>)
data class ScanList(val id: String, val name: String, val channelIds: List<String>)
data class RxGroupList(val id: String, val name: String, val talkgroupIds: List<String>)
data class TalkgroupContact(val id: String, val name: String, val number: Int, val callType: CallType)
data class PrivateContact(val dmrId: Int, val callsign: String, val name: String?,
    val city: String?, val region: String?, val country: String?)
data class Provenance(val candidateId: String, val sourceIds: List<Long>)
```

Ids are built from data that does not change between runs (ADR-0014): channels
`ch-<repeaterId>-<talkgroupNumber>-<timeslot>`, `ch-<repeaterId>-fm` and
`sx-<simplexId>`; talkgroups `tg-<network>-<number>`; zones `zone-<slug>`; RX group
lists `rgl-<short hash of their sorted talkgroup ids>`.

Discovery: each plugin module ships a Spring `@Configuration` that declares its beans
with `@Bean`, registered as auto-configuration. The app collects them as
`List<SourcePlugin>`, `List<TargetPlugin>` and so on. See ADR-0001.

### 5.6 Fit to device

`DeviceProfile` lists hard limits (max channels, zones, channels per zone, scan lists,
channels per scan list, RX group lists, talkgroups, name length per element kind,
contact capacity, supported features such as analog or dual-timeslot). Targets
contribute profiles; the `device` feature lists them.

The `generation` feature fits the IR to the profile before writing, in this order:
abbreviate names (the recipe's naming rules, then truncation), split over-full zones
(`Name 1`, `Name 2`), drop channels beyond capacity (lowest recipe order first), cap
contacts. **Every change is a report entry.** Nothing is silently dropped.

### 5.7 Generation execution

See ADR-0010.

- A generation runs asynchronously on a bounded executor of virtual threads
  (`dmr.generation.max-concurrent`, default 2). Starting one returns its
  `GenerationRun` id at once.
- Progress events (stage, message, percentage) go to an in-memory per-run event
  stream exposed as SSE (`/generations/{id}/events`). The page uses htmx 4's `hx-sse`
  extension (`dist/ext/hx-sse.js`, already in the `htmx.org` WebJar) with
  `hx-sse:connect` and `hx-sse:close="done"`. The server sends progress as unnamed
  messages holding HTML fragments with `hx-swap-oob`, and ends with a `done` event; in
  htmx 4 named events fire DOM events and do not swap. A page opened later, or after a
  restart, reads the persisted status instead.
- The recipe is snapshotted into the run, so a later edit doesn't change what a run
  produced.
- Artifacts: `${dmr.generation.artifact-dir}/<run-id>/<recipe>-<target>-<yyyyMMdd-HHmm>.zip`,
  containing the target's files, `report.json` and `report.html`.
- A report entry is `{severity: INFO|WARN|ERROR, stage: select|transform:<id>|fit|write,
code, subject, detail}`, with codes such as `NAME_ABBREVIATED`, `NAME_TRUNCATED`,
  `ZONE_SPLIT`, `CHANNEL_DROPPED`, `CONTACTS_CAPPED`, `LIVE_SOURCE_FAILED`,
  `NO_TALKGROUP_PLAN`. The stage may also be `expand`. Report
  counts are also stored on the `GenerationRun` row.
- A daily `@Scheduled` job removes artifacts older than `dmr.generation.retention`
  (default `7d`) and marks their runs `EXPIRED`.

## 6. Data and persistence

PostgreSQL with Flyway and Spring Data JDBC. One migration per change, never edited
after merge. Pool and recipe details are in ADR-0008, ADR-0009 and ADR-0012.

A null `owner_id` means shared; there is no separate visibility column. Sharing with
named users goes through the share tables (M6).

### 6.1 Tables

| Table                          | Key columns                                                                                                                                                                                      |
| ------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `account`                      | `id`, `oidc_issuer`+`oidc_subject` (unique), `username`, `email`, `callsign`, `dmr_id`, `admin`, `last_login_at`                                                                                 |
| `source`                       | `id`, `plugin_id`, `name`, `owner_id` (null = shared), `params` JSONB, `schedule` (cron, null = manual), `priority`, `enabled`                                                                   |
| `source_run`                   | `id`, `source_id`, `trigger` (SCHEDULE, MANUAL, UPLOAD), `status`, `started_by`, `started_at`, `finished_at`, `counts` JSONB, `warnings` JSONB, `error`, `upload_name`, `upload_path`      |
| `plugin_setting`               | `plugin_id`, `enabled`, `changed_by`, `changed_at`; no row means on (ADR-0037)                                                                                                                  |
| `repeater`                     | `id`, `owner_id`, `callsign`, `name`, `rx_hz`, `tx_hz`, `mode` (DMR, FM, MIXED), `color_code`, `rx_tone`/`tx_tone` (text, `C1000`/`D023N`/`D023I`), `lat`, `lon`, `city`, `region`, `country`, `network`, `status`, `retired_at` |
| `repeater_provenance`          | `repeater_id`, `source_id`, `native_key` (unique with `source_id`), `last_run_id`, `fields` JSONB (that source's normalized values), `last_seen_at`, `missed_runs`, `retired_at` (ADR-0019)          |
| `talkgroup`                    | `id`, `owner_id` (null = shared), `network`, `number` (unique per owner scope and `network`, two partial indexes), `name` (nullable; shown as `TG <number>`), `category`                        |
| `talkgroup_assignment`         | `repeater_id`, `talkgroup_id`, `timeslot`, `source_id` (together the key), `kind` (STATIC, DYNAMIC), `last_run_id`                                                                              |
| `simplex_channel`              | `id`, `owner_id`, `name`, `freq_hz`, `mode`, `color_code`, `rx_tone`/`tx_tone`, `retired_at`                                                                                                     |
| `simplex_channel_provenance`   | as `repeater_provenance`, with `simplex_channel_id`                                                                                                                                              |
| `recipe`                       | `id`, `owner_id`, `name`, `spec` JSONB (`selection`, `expansion`, `transforms`), `spec_version`; its targets in `recipe_target` (`recipe_id`, `position`, `target_plugin_id`, `device_profile_id`; ADR-0028, step 3f)                                                         |
| `recipe_share`                 | `recipe_id`, `account_id`, `created_at`: a recipe shared read-only (ADR-0039)                                                                                                                   |
| `recipe_codeplug_edit`         | `recipe_id`, `layer` (`common` or a target's `plugin/profile`), `edits` JSONB (channel fields, hidden, added channels, zone layout), `updated_at` (ADR-0045, M10) |
| `source_share`                 | `source_id`, `account_id`, `created_at`: a private source shared read-only (ADR-0038)                                                                                                         |
| `generation_run`               | `id`, `recipe_id`, `owner_id`, `recipe_name`, `status`, `started_at`, `finished_at`, `recipe_snapshot` JSONB, `artifact_path`, `report_counts` JSONB, `error`                                                            |

### 6.2 Merge and dedupe

- **Within a source:** `(source_id, native_key)` identifies a record; a re-ingest
  updates it. For scheduled and manual feed runs, a record missing from a successful
  run is kept (last good data) and gets `retired_at` after
  `dmr.catalog.retire-after-runs` (default 3) consecutive misses. An **upload** run is
  a complete snapshot: records missing from it are retired at once (ADR-0012).
- **Across sources:** two repeater records are the same repeater when they have the
  same owner scope, the same `rx_hz` and `tx_hz`, and either the same callsign (case
  insensitive) or locations within `dmr.catalog.match-radius-km` (default 2 km).
- **Field values:** each field takes the value from the highest-`priority` source
  that has one; ties go to the most recently seen. Every source's own values stay in
  `repeater_provenance.fields`, and conflicts are recorded as run warnings and shown in
  the pool browser.
- **Owner scope:** private (user-imported) records merge only with that user's other
  private records, never into shared rows. At selection time a user's private record
  replaces a shared record that matches it. Talkgroups follow the same rule, matched by
  network and number.
- **Talkgroup plans:** each source keeps its own plan per repeater; a run replaces
  that source's plan for every repeater it touches. At selection a repeater's plan comes
  from the highest-priority source that has one; plans are never merged across sources.
- **Deleting a source** deletes its provenance, assignments, runs and uploads, then
  recomputes merged rows from the provenance left. Rows with none left are deleted.
  Only admins delete shared sources; the UI offers disabling first.

### 6.3 Other storage

- **Generated artifacts**: on the `artifacts` volume, purged after the retention
  period (§5.7). Users can regenerate at any time.
- **Contacts**: never written to Postgres. Downloaded from RadioID into the
  `contacts-cache` volume, kept up to `dmr.contacts.cache-ttl` (default `6h`),
  filtered as it streams, written straight into the artifact (ADR-0003).
- **Uploads**: on the `uploads` volume, the original file kept with its `SourceRun` for
  re-processing, owned by the uploader. Size limit `dmr.ingest.max-upload-size`
  (default 5 MB).

### 6.4 CSV import format (M1)

The `source-csv-import` plugin first accepts one documented format: UTF-8, comma
separated, header row, columns matched by name (case insensitive, unknown columns
ignored with a warning). A user creates named CSV sources; each upload is a new run of
one and replaces its previous contents (§6.2). Talkgroups named in the file are private
to the uploader. An interactive column-mapping step for arbitrary CSVs comes
later (backlog, §12.1).

| Column                                     | Required  | Meaning                                                                                           |
| ------------------------------------------ | --------- | ------------------------------------------------------------------------------------------------- |
| `kind`                                     | yes       | `repeater` or `simplex`                                                                           |
| `name`                                     | yes       | display name                                                                                      |
| `callsign`                                 | no        | repeater callsign; may be left blank and added in the pool later (ADR-0019)                      |
| `rx_mhz`                                   | yes       | what the radio receives, MHz with up to 6 decimals                                                |
| `tx_mhz`                                   | repeaters | what the radio transmits; defaults to `rx_mhz`                                                    |
| `mode`                                     | yes       | `DMR`, `FM` or `MIXED`                                                                            |
| `color_code`                               | DMR       | 0–15                                                                                              |
| `ctcss_tx`, `ctcss_rx`, `dcs_tx`, `dcs_rx` | no        | analog tones (`100.0`, `D023N`, `D023I`)                                                          |
| `lat`, `lon`                               | no        | decimal degrees                                                                                   |
| `city`, `region`, `country`                | no        | location text; `country` ISO alpha-2                                                              |
| `network`                                  | no        | e.g. `BrandMeister`, `TGIF`, `local`                                                              |
| `talkgroups`                               | no        | static plan, e.g. `TS1:91,3100;TS2:3172` (network from `network`)                                 |
| `key`                                      | no        | stable native key; defaults to `callsign` (else `name`) + `rx_mhz` + `tx_mhz`, or `name` + `rx_mhz` for simplex |

A bad row becomes a run warning with its line number and is skipped. The run fails if
more than `dmr.plugins.source-csv-import.max-bad-row-ratio` (default 0.2) of rows are
bad.

## 7. External integrations

Details and links are in `SOURCES-AND-TARGETS.md`. Rules for every integration:

- A unique `User-Agent` naming the app and a contact URL, `dmr-codeplug-generator/<version>
  (+<contact URL>)`, the URL configured in a `*Datafill` (ADR-0025; no personal address).
- Respect `Retry-After` and back off on 429; no retries on auth or scope errors.
- Every fetch is a `SourceRun` with counts, timing and warnings, visible in the UI.
- Each source's terms of use are recorded in its plugin's descriptor and honoured by
  its storage policy. Attribution required by a source (RepeaterBook) is shown on the
  pages that display its data and in reports.

## 8. Security and multi-tenancy

- Spring Security as an OIDC client of Authelia (ADR-0005). Traefik routes to the app
  without the Authelia forward-auth middleware; the app does its own login.
  `/actuator/health` stays anonymous.
- In the `dev` profile and `docker/local`, a `local-login` profile replaces OIDC with
  form login for two configured users (one operator, one admin), plus HTTP Basic on
  `/api/**` for API tools such as Bruno. The app refuses to start with `local-login`
  and `prod` together (ADR-0017).
- Unauthenticated `/api/**` requests get 401; pages redirect to the login. Users
  outside the operator group get 403 and no account. `/actuator/health` shows only its
  status anonymously; details and `/actuator/info` need the operator role.
- Shared pool data is readable by all users. User imports and recipes are private by
  default, shareable read-only with other users.
- Every repository query on user-owned data is scoped by owner in the `*Service`, and
  tested.
- Secrets (OIDC client secret, RepeaterBook app token) live only server-side, in
  environment variables bound through `*Datafill`.

## 9. UI (htmx)

The pages use the console frame of the owner's homelab apps (`iot-pipeline`,
`group-notify-manager`): Bootstrap 5.3, Bootstrap Icons, a dark sidebar, a top bar with a
light/dark toggle and a user menu, toasts for notices and errors, a confirm dialog for
`hx-confirm`, and times in the browser's zone. Step 1c ported it to JTE and htmx 4
(ADR-0020); new pages use its classes rather than CSS of their own.

| Screen        | Key htmx interactions                                                                                                            |
| ------------- | -------------------------------------------------------------------------------------------------------------------------------- |
| Dashboard     | recent generations, source health badges (polling `hx-trigger="every 30s"`)                                                      |
| Sources       | list, run now, run history; upload form with progress                                                                            |
| Pool browser  | filter by area/network/mode, live search (`hx-trigger="keyup changed delay:300ms"`), provenance per record, edit fields and undo per field, add and hide records (step 1e), map later |
| Recipe editor | tabs, each its own URL, in pipeline order (ADR-0048): Overview (generate, generations, the codeplug), Sources (name, sources, contacts) and Filters (places, networks and modes, channel defaults), each with their counts, Transforms (ordered chain, one step's settings open at a time, the codeplug beside it), Targets (one or more, each with a device, ADR-0028; one target's settings at a time), Edits (the codeplug editor, ADR-0045), Sharing; one save bar per form with a guard for unsaved changes; the codeplug, raw, common (before device fitting) or as one of its radios gets it, reloaded when the chain changes (ADR-0032, ADR-0044) |
| Codeplug editor | a recipe's codeplug as a grid per layer (common, each radio): cells saved on change with undo per field, hide, add, move and reorder channels, zones edited; read-only for a shared recipe (ADR-0045, M10) |
| Generate      | run with live progress (SSE via htmx 4's `hx-sse` extension, §5.7), report, download                                             |
| Profile       | callsign, DMR ID                                                                                                                 |
| Admin         | users, schedules and retention (step 6a); plugins on/off (6b)                                                                     |

Plugin parameter forms are rendered from `PluginDescriptor.parameters`.

## 10. Operations

- One image, `eclipse-temurin:25-jre` runtime, built from `docker/Dockerfile`.
- Compose stacks per `docker/README.md`: `docker/dev` (Postgres only, app in the IDE),
  `docker/local` (whole stack on a workstation), `docker/prod` (Ansible, behind
  Traefik). No Keycloak. Authelia's OIDC client registration for the app lives in the
  homelab's Ansible, outside this repository; the app's issuer URL, client id and
  secret come from the environment.
- Volumes: `postgres-data`, `artifacts`, `uploads`, `contacts-cache`. Each is added to
  the `local` and `prod` stacks in the milestone that first needs it.
- Actuator: per-feature and per-plugin health and info.
- Scheduled ingests via Spring scheduling. One instance only; add ShedLock if that
  ever changes.

## 11. Testing strategy

Every test runs in `./gradlew build`, except opt-in live smoke tests.

- **Golden-file tests** for every target: a fixed IR in, byte-for-byte expected CSV or
  YAML out, under `src/test/resources/golden/` of the target module. Re-validate goldens
  by importing them into the real CPS when a CPS version changes.
- **Recorded-response tests** for each feed and scraper (WireMock, in-process), plus an
  opt-in live smoke test per source (`-PliveTests`).
- **Testcontainers Postgres** for catalog merge and owner-scoping tests.
- **Security tests** with Spring Security's `oidcLogin()` test support; no identity
  provider needed.
- **Streaming test** for contacts: generation of a 300k-row contact list stays within
  a fixed heap budget.

## 12. Milestones

Each step (`1a`, `1b`, ...) is one branch and one pull request. Exit criteria are
marked **[auto]** (covered by a test in `./gradlew build`) or **[manual]** (the owner
checks by hand; the PR lists these under "Manual checks").

| #   | Milestone                 | Status      |
| --- | ------------------------- | ----------- |
| 0   | Walking skeleton          | In progress (homelab login check pending) |
| 1   | First end-to-end codeplug | In progress (qdmr and DM-32UV checks pending) |
| 2   | Streamed contacts         | In progress (2a, 2b done; DM-32UV contacts check pending) |
| 3   | Online feeds              | In progress (3a–3f done; manual checks pending) |
| 4   | Recipes and transforms    | In progress (4a–4e done; qdmr, on-air and preview checks pending) |
| 5   | The owner's other radios  | In progress (5a–5f done; qdmr, CPS, RadioFoundry and CPEditor checks pending) |
| 6   | Sharing and admin screens | Done (manual checks pending) |
| 7   | Scrapers and RepeaterBook | In progress (7a done; 7b waits for RepeaterBook API access) |
| 8   | Codeplug imports          | Done (manual checks pending) |
| 9   | Deployment readiness      | In progress (9a done) |
| 10  | Codeplug editor           | Done (10a–10e; [manual] checks pending) |
| 11  | A run's codeplug          | Done (11a, 11b; [manual] checks pending) |
| 12  | Radio-only settings       | Done (12a–12c; [manual] checks pending) |
| 13  | Recipe page tabs          | Done (13a to 13g; [manual] checks pending) |
| 14  | Pattern renames           | Done |
| 15  | Scan lists like zones     | Done |
| 16  | Editor filters            | Done |
| 17  | Zone suffix for channel names | Done (17a, 17b; [manual] checks pending) |

### M0 Walking skeleton

Done at scaffold: repository, Docker stacks, Postgres with Flyway, health and info, the
sample `home` feature.

| Step | Delivers                                                                                                                                                                                                  | Exit criteria                                                                                                                                                                                                                                                                                                              |
| ---- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 0a (done) | Gradle multi-module: `build-logic` conventions, `plugin-api` and an empty `plugins/` included by `settings.gradle.kts`; `plugin` feature collecting plugins (none yet) with health, info, `dmr.plugin.required` and `/api/plugins` (ADR-0016); Bruno collection | [auto] build green; [auto] context loads with zero plugins and `/actuator/info` lists them                                                                                                                                                                                                                                 |
| 0b (done; [manual] homelab check pending) | `account` feature and `security` package: OIDC client (prod), `local-login` form login (dev/local), account provisioning on first login, group-to-role mapping, profile page; `web` layout; remove `home` (ADR-0017) | [auto] anonymous request redirected to login; [auto] OIDC user with operator group gets an account row, without it gets 403; [auto] admin group gives `ROLE_ADMIN`; [auto] `local-login` with `prod` fails startup; [manual] `docker compose` local stack: log in, health green; [manual] homelab: log in through Authelia |

### M1 First end-to-end codeplug

| Step | Delivers                                                                                                                                                                                    | Exit criteria                                                                                                                                        |
| ---- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------- |
| 1a (done) | `plugin-api`: descriptor, parameter schema, candidate set, IR, source/transform/target interfaces and supporting types (ADR-0011, ADR-0014, ADR-0018); parameter validation in `plugin`; `GET /api/plugins/{id}` | [auto] unit tests for parameter parsing and validation                                                                                               |
| 1b (done) | `catalog` pool tables and merge (§6), `ingest` with upload runs, `source-csv-import` plugin (§6.4), sources page with upload and run history, read-only pool browser (ADR-0019)                        | [auto] Testcontainers: re-import updates, doesn't duplicate; cross-source merge; private rows invisible to another user; [auto] CSV bad-row handling |
| 1c (done) | console UI in the style of the owner's homelab apps (`iot-pipeline`, `group-notify-manager`): Bootstrap 5.3 and Bootstrap Icons WebJars; dark sidebar, sticky top bar, light/dark toggle, user menu, toasts, confirm dialogs, local times; dashboard at `/`; sources, pool, profile, error and local login pages restyled; their behaviour ported to htmx 4 | [auto] every page renders for an operator, the dashboard included; [auto] htmx error responses are not swapped into the page; [manual] the look matches the homelab apps in light and dark |
| 1d (done) | `source-cpeditor-import` plugin: reads CPEditor's own files for Radioddity radios, the JSON codeplug and the CSV channel export (detected by content), grouping per-talkgroup channels into repeaters by frequency pair and zone place, with talkgroup plans and talkgroups named from the contacts; parameters `network` (default BrandMeister) and `skipZones`; source parameter forms rendered from the plugin's descriptor (§9), a Settings card on the source page and `PUT /api/sources/{id}/params` (ADR-0021) | [auto] the JSON and CSV forms of one codeplug import to the same pool rows; [auto] parameter forms validate; [manual] the owner's DB25-D codeplug imports |
| 1e (done) | pool editing (workflow step 2; ADR-0022): edit a repeater's or simplex channel's fields in the browser (callsign, name, color code, tones, position, place, network, status), kept as the user's own edit layer over the merged values; edited and source values shown side by side, undo per field; edit a repeater's talkgroup plan (owner, 2026-12-11); add a record by hand; hide a record from one's own pool | [auto] an edit survives a re-import of its source; [auto] edits are private to their user, also on shared rows; [auto] undo restores the merged value; [manual] add callsigns to imported repeaters in the browser |
| 1f (done) | `target-qdmr` writing qdmr 0.15.x extensible YAML (ADR-0023); a generic qdmr device profile                                                                                                            | [auto] golden tests: digital and analog channels, zones, talkgroups, RX group lists; [manual] golden opens in qdmr 0.15.1 without errors             |
| 1g (done) | minimal `recipe` (ADR-0024) (name, select by sources + country/region, target + profile) and `generation` (select, expand per ADR-0013, one zone, run async per §5.7, ZIP + report, download)          | [auto] end-to-end test: CSV in, ZIP with YAML and report out; [auto] expansion rules of ADR-0013; [auto] refuses without callsign or DMR ID; [manual] that YAML opens in qdmr and writes to the DM-32UV |

### M2 Streamed contacts

Research (ADR-0025): qdmr's call-sign database is RadioID's `users.json` format, loaded
by `dmrconf write-db --database=<file>`; qdmr 0.15.1 supports it on the DM-32UV, up to
50,000 entries. RadioID publishes `user.csv` (17 MB) and `users.json` (86 MB) without a
key, refreshed daily.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 2a (done) | `contacts` feature: shared file cache on the `contacts-cache` volume (TTL, one download at a time, stale fallback with a warning; ADR-0003), User-Agent with the contact URL (§7); `ContactSourcePlugin` reads a declared download (ADR-0025); `source-radioid-contacts` streaming `user.csv` with country, region and limit filters; health and info for the cache | [auto] recorded-response tests: download, cache hit, stale fallback, no file; [auto] filters; [auto] heap budget test: 300,000 rows read in a small fixed heap |
| 2b (done) | recipe `contacts` section (off by default; countries, regions, limit) in the form, API and preview; generation streams the filtered contacts into the target; `target-qdmr` writes `callsign-db.json` and `README.txt` with the `dmrconf write-db` command; DM-32UV device profile (50,000 contacts) and `CONTACTS_CAPPED`; report counts | [auto] contacts in the output, none in the database; [auto] cap by profile and recipe; [auto] golden `callsign-db.json`; [manual] contacts on the DM-32UV via `dmrconf write-db` |

### M3 Online feeds

Research (ADR-0026): RadioID's `rptrs.json` (6 MB, daily, no key) lists 11,367 DMR
repeaters with each one's static BrandMeister talkgroups; BrandMeister's API lists every
talkgroup's name without a key. Places and networks are normalized first (ADR-0027).

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 3a (done) | place and network normalizer in `plugin-api` (ISO 3166-1 countries, ISO 3166-2 regions for the US and Canada, network aliases; ADR-0027), applied at ingest and to pool edits; recipe and contact filters accept any spelling; existing data normalized by a migration; pages show short regions | [auto] normalizer cases; [auto] `VT`, `Vermont` and `US-VT` select the same repeaters; [auto] the migration normalizes existing rows |
| 3b (done) | feed runs (ADR-0026): `SourceHttp` with the §7 User-Agent; shared sources created and managed by admins only; "Run now"; cron schedules per source (default daily 06:00 UTC); one run per source at a time; run history with trigger and starter; dashboard and health show shared feeds' last runs | [auto] recorded-response test of a feed run through `SourceHttp`; [auto] a schedule starts a run; [auto] re-run merges without duplicates, misses retire after `retire-after-runs`; [auto] operators cannot create, run or change shared sources |
| 3c (done) | `source-brandmeister-talkgroups`: every BrandMeister talkgroup and its name | [auto] recorded-response test; [auto] re-run updates names without duplicates |
| 3d (done; [manual] schedule check pending) | `source-radioid-repeaters`: `rptrs.json` filtered by Countries (default United States) and Regions; tx from the offset; network normalized; static BrandMeister plans by timeslot; credit link | [auto] recorded-response test; [auto] filters; [auto] plans and talkgroups join the BrandMeister talkgroups by number; [manual] local stack: shared RadioID and BrandMeister sources on a schedule a few minutes ahead run on time, and a `VT` recipe picks up their repeaters |
| 3e (done) | delete a generation on its own (ADR-0028): from its page and the Generations list, with a confirmation; its ZIP goes with it; not while queued or running | [auto] deleting removes the run and its ZIP; [auto] a running generation, and another user's, cannot be deleted |
| 3f (done) | recipes with several targets (ADR-0028): `recipe_target` table (a migration moves each recipe's target); the recipe form adds, removes and orders targets; Generate starts one generation per target, or one target alone; each run records its target and device | [auto] the migration keeps every recipe's target and every run's device; [auto] Generate on a two-target recipe gives two runs, each with its target's file and contact cap; [auto] one target failing leaves the other run succeeded; [manual] a recipe with qdmr (any radio) and qdmr DM-32UV generates both |

The homelab check of scheduled runs moves to the hamsrv00 deployment (owner,
2026-12-11), with the Authelia login check.

### M4 Recipes and transforms

Planning (ADR-0029): a United States recipe over the RadioID feed expands to 12,697
channels in one zone, where the DM-32UV holds 4,000 channels in 250 zones of 64. The fit
step comes first, so every recipe gives a codeplug the radio accepts; the transforms that
shape it follow. RadioID's repeaters have no coordinates, so nothing ranks by distance
yet.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 4a (done) | fit to device (ADR-0029): core step after the transforms, per target; features, channels, talkgroups, RX group lists, zones (split), scan lists (split) and names (shortened, unique), each change a `fit` report entry; the DM-32UV profile gets qdmr 0.15.1's full limits; report pages show 200 entries per code | [auto] same recipe, generic and DM-32UV profiles, two outputs matching goldens with their reports; [auto] each limit's rule has a test; [auto] a fitted IR is always within the profile |
| 4b (done) | `transform-core` module and the recipe editor's Transforms card (add, move, remove, parameters per plugin); first transform: Names (template, abbreviations, fitted to the device) | [auto] the chain runs in order with each step's parameters; [auto] bad parameters are refused when saving; [auto] Names goldens for two name lengths |
| 4c (done) | Zones (site, city, region, network, band, one) and Scan lists (per zone, none) transforms; new recipes start with Zones, Names, Scan lists and Order | [auto] goldens per zone mode; [auto] each channel scans its zone's list |
| 4d (done; on-air check pending) | Order transform; recipe settings for power and analog bandwidth; selection by network and mode | [auto] a one-repeater change gives a one-zone diff; [auto] power, bandwidth and filters reach the output; [manual] a DM-32UV codeplug from a real recipe loads in qdmr and works on air |
| 4e (done; [manual] check pending) | neutral codeplug preview (ADR-0032): a Codeplug card below Generations on the recipe page with the codeplug before the fit to a device (select, expand, transform chain), with zones and their channels, talkgroups, RX group lists, scan lists and the report entries; with contacts on, the matching DMR contacts counted in the cached list (never downloading) and what each radio gets; reloads when the chain changes; a channel row budget; `GET /api/recipes/{id}/codeplug` | [auto] the preview matches a generation's codeplug for a profile without limits; [auto] names stay whole and zones are not split where a radio's profile would fit them; [auto] the card renders for an operator without a callsign, and not for another user's recipe; [auto] zones past the row budget show counts only; [auto] a Transforms card change asks the card to reload; [auto] contacts are counted per filter, capped per radio and by the recipe, and never downloaded for the count; [manual] the owner's GD-168 recipe shows its zones and channels before generating |

### M5 The owner's other radios

Planning (ADR-0030): the GD-168 is an AnyTone AT-D168UV, which qdmr 0.15.1 supports
(`d168uv`) and whose own CPS imports the AnyTone CSV set through an `.LST` file. The
DB25-D has no qdmr support and Radioddity's CPS dropped CSV import, so it gets CPEditor's
`.json` codeplug, built from a base file the owner uploads. A DM-32UV CPS CSV target joins
M5 so the DM-32UV can be programmed before qdmr runs on the owner's machine.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 5a (done; qdmr check pending) | qdmr `d168uv` device profile for the GD-168: limits from qdmr 0.15.1 and the GD-168 manual; `README.txt` names `dmrconf --radio=d168uv` | [auto] golden for the `d168uv` profile; [manual] the codeplug loads in qdmr and writes to the GD-168 |
| 5b (done) | per-target settings: a recipe's target carries its plugin's parameters, including an uploaded base file, edited on the recipe page and passed as `TargetContext.params` | [auto] settings are checked when saved and reach the plugin; [auto] a base file is private and removed with its recipe |
| 5c (done) | `target-dm32uv-cps`: the DM-32UV CPS CSV set (channels, zones, talkgroups, RX group lists, scan lists) in the CPS's own export layout | [auto] goldens; [manual] imported into the DM-32UV CPS, written to the radio and used on air |
| 5d (done) | qdmr `radiofoundry` device profile for radios running RadioFoundry firmware, such as the DM-32UV: the Codeplug Editor's limits, boot text in qdmr's `boot` block, no scan lists, contacts as a RadioID `user.csv`, a README with the editor's steps (ADR-0031) | [auto] goldens for the YAML, the users file and the README; [manual] opened in the RadioFoundry Codeplug Editor, written to the DM-32UV and used on air |
| 5e (done; [manual] checks pending) | `target-anytone-cps` with a `gd168` profile (ADR-0033): `Channel`, `RadioIDList`, `Zone`, `ScanList`, `TalkGroups`, `ReceiveGroupCallList` and, with contacts, `DigitalContactList` CSVs in the CPS export's form, a `codeplug.LST` under the export's file numbers, and a README; power Low, Middle, High, Turbo; an optional base export (ZIP of a CPS export folder) whose settings files and `.LST` are carried into the output | [auto] goldens; [auto] names plain, unique and within 16 characters; [auto] with a base export, its settings files and numbering are kept and the generated files replace theirs; [auto] contacts streamed into `DigitalContactList.CSV`; [manual] imported into the GD-168 CPS (with and without a base export), written to the radio and used on air |
| 5f (done; [manual] checks pending) | `target-cpeditor` with a `db25d` profile (ADR-0034): `codeplug.json`, the uploaded base CPEditor `.json` (required) with its `Contacts`, `RX groups`, `Scan lists` and `Zones` replaced and the radio name and DMR ID set, every other setting kept; channels in no zone go to added `Other` zones; talkgroups and private contacts share the 2000-entry contact list; names of 10 characters; low and high power; APRS channel references reset | [auto] goldens; [auto] the CPEditor import reads the output back to the same repeaters; [auto] the base's settings are kept; [auto] without a base the generation is refused; [manual] opened in CPEditor, written to the DB25-D and used on air |

### M6 Sharing and admin screens

Planning (ADR-0035): operators share imports and recipes read-only with named users; a
shared recipe is viewed and copied, not generated from as it stands. Admins get Users,
Schedules, Retention and Plugins pages; plugins switch on and off at runtime. Artifact
retention itself was built in step 1g (daily purge after `dmr.generation.retention`, with
its test); 6a shows it.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 6a (done; [manual] check pending) | `admin` feature (ADR-0036): admin-only pages under `/admin` and an Admin sidebar section; Users (accounts with role, logins and counts, read-only), Schedules (shared sources with cron, next and last run), Retention (period, ZIPs and their size, last purge); the same as JSON under `/api/admin` | [auto] operators get 403 on every admin page and endpoint, and no Admin section; [auto] each page lists what the database holds; [manual] the pages in light and dark |
| 6b (done; [manual] check pending) | plugins on and off at runtime (ADR-0037): `plugin_setting` table, admin Plugins page with kind, version, on or off, required, last switch and a switch; an off plugin is not offered for new sources, targets or transforms, does not run (scheduled runs skipped and recorded, Run now and uploads refused), fails a generation that needs it up front, and shows as off where it is used; required plugins cannot be switched off | [auto] each of those effects; [auto] switching back on restores recipes and sources unchanged; [auto] operators cannot switch plugins |
| 6c (done) | sharing imports (ADR-0038): `source_share`; the owner shares a private source with users by username and takes it back; the user sees it read-only, marked "shared by", and its records in the pool and in recipe selection, without the owner's pool edits or hidden records | [auto] a second user sees nothing of the first's private sources until shared, and nothing after it is taken back; [auto] the owner's edits and hidden records stay private; [auto] the user cannot upload, edit, run or delete it |
| 6d (done) | sharing recipes (ADR-0039): `recipe_share`; a "Shared with me" list; the shared recipe read-only with its Codeplug preview built from the viewer's own visibility; Copy makes the viewer's own recipe without base files or sources the viewer cannot see, listing what was left out | [auto] a second user sees nothing of the first's recipes until shared; [auto] the viewer's preview holds nothing private of the owner's that is not shared; [auto] the copy is independent and leaves out base files and unseen sources; [auto] a shared recipe cannot be generated from or changed by the viewer |

### M7 Scrapers and RepeaterBook

Planning (ADR-0040): the first scraper reads the New England Digital Emergency
Communications Network's repeater pages (nedecn.org), chosen by the owner: about 100
repeaters with their timeslot and talkgroup plans, a network the RadioID and BrandMeister
feeds do not cover. RepeaterBook waits for API access, which the owner has not applied
for yet (§12.3); its step is planned but not started until a token exists.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 7a (done; [manual] check pending; ADR-0040 amended) | `source-nedecn`, a scheduled shared feed (`PERSIST`) parsed with jsoup (ADR-0040): the repeaters index gives each repeater's callsign, city, state, output frequency with its offset sign, color code, DMR ID and network; each repeater's own page gives its offset and its plan, one assignment per line, `*` (PTT activation) as `DYNAMIC` and the rest `STATIC`, with the talkgroup names. Polite by design: robots.txt read at the start of every run and obeyed, one request at a time with a configurable pause between pages (default 2 s), weekly default schedule. Trustee names and e-mail addresses are never kept. A run that cannot find the index table fails and keeps the last good data; a repeater page that does not parse is a warning and the repeater keeps the index's values without a plan. Its plugin page credits and links nedecn.org | [auto] recorded tests on made-up pages in the site's structure (made-up callsigns, no copies of the site): index rows, offset signs, `STATIC` and `DYNAMIC` assignments, talkgroup names; [auto] a robots.txt `Disallow` covering the pages stops the run before any page is fetched; [auto] a page without the index table fails the run and the pool keeps the previous records; [auto] a broken repeater page warns and keeps that repeater without a plan; [auto] the pause comes between page requests; [manual] a live run on QA against nedecn.org, checking the Vermont repeaters and their plans |
| 7b | RepeaterBook (`CACHE_TTL`), once the owner has API access: fetched per generation for the recipe's area, held in a short-lived cache and never in the pool tables; the app token stays server-side; 429 backs off with `Retry-After`; an authenticated redirect stops; RepeaterBook credited and linked wherever its data shows. Planned in detail when the token exists | [auto] RepeaterBook data never in pool tables; [auto] recorded tests of the API responses; [manual] attribution shown |

### M8 Codeplug imports

Planning (ADR-0041), from the backlog at the owner's choice (2026-12-13): import the
codeplugs the owner already has in other tools' native formats, as private sources like the
CPEditor import (step 1d, ADR-0021). The rules ADR-0021 set for turning a codeplug's
channels into repeaters, simplex channels and talkgroup plans move into the plugin API, so
every codeplug import reads channels the same way. Each import is checked by reading back
what the matching target writes. Interactive CSV column mapping stays in the backlog.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 8a (done; [manual] check pending) | `pluginapi.codeplug`: ADR-0021's channel model and grouping (frequency pairs split by zone place, mode from the channels, most common value wins with a warning, names, callsigns from channel names, plans from group-call channels, native keys) moved out of `source-cpeditor-import`, which keeps its behaviour; `source-qdmr-import` reads a qdmr YAML codeplug (`channels`, `zones`, `contacts`; `groupLists` not read, ADR-0041 amendment) with the same `network` and `skipZones` settings | [auto] the CPEditor import's tests pass unchanged; [auto] a made-up qdmr codeplug imports to the expected repeaters, simplex channels and plans, FM tones included; [auto] what `target-qdmr` writes reads back to the same repeaters and talkgroups; [manual] import the owner's GD-168 qdmr backup |
| 8b (done; [manual] check pending) | `source-anytone-import`: a ZIP of an AnyTone CPS CSV export (`Channel.CSV` required, `Zone.CSV`, `TalkGroups.CSV`; the GD-168 layout of ADR-0033), columns found by header name; RX group lists and other files in the ZIP ignored (ADR-0041 amendment); mixed channels read by transmit mode; UTF-8 or Windows-1252; an unpacked-size limit | [auto] a made-up export imports as expected; [auto] what `target-anytone-cps` writes reads back to the same repeaters and talkgroups; [auto] a ZIP without `Channel.CSV` fails the run; [manual] import the owner's GD-168 CPS export folder, zipped |
| 8c (done; [manual] check pending) | `source-chirp-import`: a CHIRP CSV export, analog only: `Duplex` `+`, `-` and `split` give repeaters, blank gives simplex; `Tone`, `TSQL`, `DTCS` and `Cross` tone modes; `FM` and `NFM`; other modes, `Duplex` `off` and other tone modes skipped with a warning. CHIRP has no zones, so no places | [auto] a made-up CHIRP export imports to the expected repeaters and simplex channels with their tones; [auto] unsupported rows warn and are skipped; [manual] import a CHIRP file the owner has, if any |

### M9 Deployment readiness

Planning (ADR-0042), at the owner's choice (2026-12-14): `hamsrv00` is deployed from the
owner's separate deployment repository, which keeps code development and deployment apart.
This repository prepares what that one needs: a versioned image it can pull, and a written
contract for running it. Production starts with an empty database. Ansible, host settings
and secrets stay in the deployment repository.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 9a (done; [manual] check pending) | Releases: the version in `gradle.properties` (0.1.0 first, semver after); build info in the jar, so `/actuator/info` reports the version and commit; `scripts/release.sh` checks a clean, up-to-date `main`, runs `./gradlew build`, builds the image with OCI labels (version, commit, source) and tags it `ghcr.io/brulejr/dmr-codeplug-generator:<version>`, then with the owner's consent pushes it and the `v<version>` git tag (`--dry-run` stops before pushing); `docker/prod` pulls a tag instead of building | [auto] `/actuator/info` reports the build version; [auto] the release script refuses a dirty tree, a branch other than `main`, a `-SNAPSHOT` version and an existing tag (shell test); [manual] the owner logs in to GHCR, releases 0.1.0, and the package is private |
| 9b | `docs/DEPLOYMENT.md`, the contract for the deployment repository: image and pull login; environment (required and optional); volumes and which to back up; networks and the Traefik route; the Authelia OIDC client and groups; health for Docker and Traefik; outbound hosts the feeds reach; first start (empty database, Flyway migrations, the first admin by group); upgrades (backup, pull, migrate forward), rollback by restore; backups (`pg_dump` and the uploads volume); resources. The released image is started with the `prod` profile to check what the contract says | [auto] the `prod` profile refuses to start without its required settings, naming them; [manual] the image starts with the `prod` profile against a local PostgreSQL and its health is UP once the issuer answers; [manual] the owner's deployment repository deploys 0.1.0 to `hamsrv00` and the homelab Authelia login works (closes step 0b's check) |

### M10 Codeplug editor

Planning (ADR-0045), from the backlog at the owner's choice (2026-12-15): a CHIRP-like
editor for what the transforms cannot express, on a page of its own. Edits are kept per
recipe in layers, common for every radio and one per radio, and replayed over the pool on
every preview and generation. The owner chose channel fields, zones and order, hiding and
adding channels; edits travel with a shared or copied recipe. Radio-only settings (a target's
own channel and radio options) come in a later milestone, in the radio layer's reserved
`settings`.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 10a (done) | Edit model and the common layer (ADR-0045 amendment for 10a): `recipe_codeplug_edit` (Flyway); the versioned edits document; channel field edits (name, power, scan list; bandwidth on FM) and hidden channels, applied after the transforms in previews (common and radio views) and generations, each change and each unused edit reported (`edit:common`); values checked when saved; the REST API for fields, undo and hiding, with Bruno requests; Copy takes the edits, and a shared recipe's preview shows them | [auto] a field edit and a hidden channel show in the common and radio views and in the generated files; [auto] edits survive a re-import of the pool; [auto] an edit whose channel is gone is reported `EDIT_UNUSED` and kept; [auto] bad values are refused, naming the field; [auto] a viewer cannot change edits (404), sees them in the preview, and a copy keeps them |
| 10b (done; [manual] check pending) | The editor page for the common layer (ADR-0045 amendment for 10b): `/recipes/{id}/codeplug/edit` from an Edit button on the Codeplug card; the grid in the card's columns with a zone filter (every zone, one, none, hidden); editable cells saved on change, edited cells marked with undo per field; hide and show per row; unused edits listed with Delete; Reset layer with a confirm; read-only for a shared recipe | [auto] a cell saved by htmx changes the edit and the row re-renders with its mark; [auto] undo removes one field's edit; [auto] a viewer gets the page without inputs and 404 on every change; [manual] edit a few channels of the owner's recipe, generate, and see the changes in the radio's CPS |
| 10c (done; [manual] check pending) | Zones and order (ADR-0045 amendment for 10c): the whole-layout zone edit (rename, add, remove, reorder zones; move channels between zones; reorder within a zone), the channel order following an edited layout; new pool channels placed by their transformed zone's id or in `New`, reported `EDIT_NEW_CHANNEL`; the editor's zone panel and row moves (up, down, to zone); `PUT`/`DELETE .../zones` | [auto] an edited layout shows in the views and the generated zones in its order; [auto] a channel new to the pool lands in its zone or in `New`, with a warning; [auto] a gone channel leaves the layout silently; [auto] undoing the layout brings back the Zones transform's zones; [manual] the zone panel and row moves work in a browser, and a radio's CPS imports the edited zones |
| 10c2 (done; [manual] check pending) | Editor performance (ADR-0045 amendment for 10c2), measured on a made-up pool of 3,000 channels in 400 zones: the grid sent a page at a time, the next loading as it scrolls; the Zones body loaded when its section opens; one shared zone list in place of a menu per row; the filter swapping only the grid, a zone change only the Zones body with the grid's first page and headers out of band; gzip for pages, fragments and JSON; the pool's talkgroup plans read in two queries, not one per repeater; the Order transform's quadratic step fixed; the 250-zone guard raised | [auto] the page sends one page of rows and a row that fetches the next; [auto] the Zones body is not in the page and loads from its own route; [auto] a row's zone is chosen by name among the zones; [auto] a layout of 400 zones is accepted; [manual] the editor feels quick on a large recipe of yours |
| 10d (done; [manual] check pending) | Added channels (ADR-0045 amendment for 10d): FM and DMR channels that exist only in the recipe (`hand-<n>`), every field checked as the pool's hand-added records are, a DMR channel's talkgroup chosen among those the viewer sees; an Add a channel section in the editor, added rows with editable frequencies and Remove; `POST .../channels`, `DELETE .../added/{id}` | [auto] an added channel is in the views, its zone and the generated files; [auto] bad values and an unseen talkgroup are refused; [auto] removing it removes it everywhere, the layout included; [manual] an added channel imports into a radio's CPS |
| 10e (done; [manual] check pending) | Radio layers (ADR-0045 amendment for 10e): each recipe target's edits applied after its fit, then the fit again; saved values checked against the radio's profile (name lengths, channels per zone, zone and channel counts); the editor's layer menu; a layer deleted with its target; the radio layer's `settings` reserved, unused | [auto] a radio edit shows in that radio's view and files only; [auto] a value past the radio's limits is refused, naming the limit; [auto] a grown pool is fitted again after the radio edits, with the fit's report; [auto] removing a target deletes its layer; [manual] give the DB25-D shorter names than the DM-32UV and check both radios |

### M11 A run's codeplug

Planning (ADR-0046), from the backlog at the owner's choice (2026-12-15): what a generation
wrote, shown on the run's page in the Codeplug card's tables, rather than only in the ZIP's
files. It is kept when the run writes it, as the pool, the recipe and its edits change after.
Radio-only settings (§12.1) come after this.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 11a (done) | Keeping the codeplug (ADR-0046, decisions 1 to 4): a generation prepares its fitted codeplug as its target writes it and keeps its tables as `codeplug.json` beside `report.json` (not in the ZIP), deleted with the run and by the purge; `GET /api/generations/{id}/codeplug` in the preview's shape, with the run's report entries; a Bruno request | [auto] a run's codeplug matches what it wrote (the DM-32UV's `channels.csv`, row for row); [auto] it stays as written after the pool and the recipe's edits change; [auto] another user's run, a run without the file and a deleted run are 404; [auto] deleting a run and the purge remove the file |
| 11b (done; [manual] check pending) | The run's page (ADR-0046, decision 5): a Codeplug card under the report with the recipe card's tables (zones with their channels, talkgroups, RX group lists, scan lists), folded, with the channel row budget; the tables shared by both cards; a note when the run kept none | [auto] the page shows the run's zones and channels, its counts in the Run card only; [auto] a run without the file shows the note; [auto] the recipe page's card renders as before; [manual] open a run of one of your recipes, change the pool, and see the run's page still show what was written |

### M12 Radio-only settings

Planning (ADR-0047), from the backlog at the owner's choice (2026-12-15): channel settings a
radio has and the common IR doesn't, edited in the codeplug editor's radio tabs. The owner
chose four for the first pass (power in the radio's own levels, RX only, TX admit, squelch
level), set for the radio, a zone or a channel, the narrower winning. Radio-wide options stay
as each target's settings on the recipe page (ADR-0030).

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 12a (done; [manual] check pending) | The model, end to end on the DM-32UV CPS target (ADR-0047, decisions 1 to 4 and 6): `TargetPlugin.channelSettings(profile)` and `TargetContext.channelSettings(channelId)` in the plugin API; `settings`, `zoneSettings` and `radioSettings` in the radio layer, checked against the target's specs when saved, resolved channel, zone, radio, default; `SETTING` and `EDIT_UNUSED` report entries; the REST API with Bruno requests; the DM-32UV CPS target declares `power` (Low, Middle, High), `rxOnly` (Forbid TX), `txAdmit` (TX Admit) and `squelch` (Squelch Level) and writes them | [auto] without settings the DM-32UV files are unchanged (golden); [auto] a radio, a zone and a channel value each reach `channels.csv`, the narrower winning; [auto] an unknown key or bad value is refused by name; [auto] a value for a gone channel or zone is kept and reported; [auto] another radio's files and views don't change; [manual] import a DM-32UV codeplug with an RX-only zone and a Middle-power channel into its CPS |
| 12b (done; [manual] check pending) | The editor and views (ADR-0047, decision 5): the Radio settings section, zone settings in the Zones panel, the grid's Settings column with its editor under the row, each marked with undo; a Settings column in the radio views and the run's codeplug | [auto] each level saves by htmx and comes back marked, with undo; [auto] the grid shows a channel's own values apart from inherited ones; [auto] the radio view and the run's codeplug show the effective settings; [auto] the common tab has no settings; [manual] set an RX-only zone in the editor and see it in the radio view |
| 12c (done; [manual] checks pending) | The other targets: qdmr (`power`, `rxOnly`, `admit` as `txAdmit`, `squelch`, per profile; for the DM-32UV also analog and digital mic gain and the TX timer, which the DM-32UV CPS's CSV import cannot carry, at the owner's request), AnyTone CPS (`power` with Turbo, `rxOnly` as PTT Prohibit, `txAdmit` as Busy Lock/TX Permit) and CPEditor (`power`, `rxOnly`, `txAdmit` as TX Policy), each with only the settings its radio has | [auto] without settings each target's files are unchanged (golden); [auto] each declared setting reaches its column or key; [manual] the GD-168 through qdmr and the DB25-D through CPEditor take an RX-only channel and a TX admit |

### M13 Recipe page tabs

Planning (ADR-0048), at the owner's request (2026-12-17): the recipe page's edit cards, stacked
in a narrow side column, are busy and hide what is being edited and where Save is. The owner
compared tabs, a side menu, a drawer, edit in place and a dialog, and chose tabs. The working
version is 0.3.0-SNAPSHOT.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 13a (done; [manual] check pending) | The tab frame (ADR-0048, decision 1): the header (name, targets, Delete), a server-drawn tab bar of plain boosted links, `GET /recipes/{id}` (Overview: Generate, Generations, Codeplug), `/selection`, `/transforms`, `/targets` and `/sharing`, each rendering only its own tab; today's cards moved into their tabs as they are, the Codeplug card beside the chain; every action stays on its tab (a saved recipe returns to Selection). The Recipes list at full width with a New recipe button, and `GET /recipes/new` asking only a name and targets, then opening the new recipe's Selection tab (amendment for 13a); targets as bullets in the list and the recipe header; the list's rows with sharing, edits and switched-off badges, missing required files, a Selects summary and the last generation, from one query | [auto] each tab's URL renders its tab, marked current, and no other tab's content; [auto] only Overview and Transforms load the Codeplug; [auto] `/recipes/{id}` is still the recipe (Overview); [auto] each existing action answers on its own tab; [manual] change tabs, go Back, open a bookmarked tab; [auto] the list has New recipe and no form, its targets as bullets; [auto] the header lists targets as bullets; [auto] New recipe asks only a name and targets, creates over the defaults and opens Selection with "Created"; a missing name gives the form back and creates nothing; [auto] a row shows its share count, edited mark, missing files, Selects summary and last run, and a switched-off transform; [manual] create a recipe from New recipe and finish it on Selection; [manual] the list reads well with the owner's recipes |
| 13b (done; [manual] check pending) | One way of saving and the Selection tab (decisions 2 to 4, as tuned): the sticky save bar (the count of unsaved changes, Cancel, Save) for a form marked `data-save-bar`; each field carrying its saved value, marked when changed, with its own Undo (the target list's from the server), its panel and the tab marked too; the guard in `console.js`; the Selection form in panels (Name, Sources and places, Networks and modes, Channel defaults, DMR contacts, and the targets until 13d) with the selection's counts above it; Save stays on the tab, refreshing the counts and, out of band, the header | [auto] the Selection tab has the panels, tracked fields and a save bar; [auto] the new-recipe form uses the name and target sections, untracked (the amendment for 13a); [auto] a changed target list is marked and its Undo gives the saved list back; [auto] a save stays on the tab, says Saved and shows the new counts; [auto] a renamed recipe's header changes with the save; [auto] a bad value comes back by its field, nothing saved; [auto] Cancel gives the saved values back; [manual] with unsaved changes, a tab, a sidebar link and closing the window each ask first, and nothing asks after Save; [manual] a changed field, its panel and the tab are marked, and Undo puts the field back |
| 13c (done; [manual] check pending) | Transforms one at a time (decision 5): compact rows with a one-line summary of each step's settings, up, down, remove and Edit; Edit opens that step's settings under its row with the save bar and tracked fields, the others closed; Cancel closes it | [auto] each row shows its step's settings in summary; [auto] Edit opens only that step's form; [auto] a saved step closes, its row's summary changes, and the Codeplug is told to reload; [auto] a bad value keeps the step open with the error by its field; [manual] edit a step and see the Codeplug beside it change; [manual] with a step changed, another step's Edit, moving a step and a tab each ask first |
| 13d (done; [manual] check pending) | Targets in one place (decision 6): the target list leaves the Selection form for the Targets tab; add, move and remove saved at once, a removal with uploaded files confirmed and its files deleted; one target's settings and files at a time, chosen by pills marked when a required file is missing, its values with the save bar and tracked fields | [auto] saving Selection keeps the targets as they are; [auto] adding, moving and removing a target are saved at once; [auto] removing a target with files asks first and deletes its files; [auto] a pill per target, the one missing a required file marked; [auto] saving a target's values or uploading a file stays on that target; [manual] upload a base codeplug on the Targets tab and generate; [manual] with a target's values changed, another pill and a tab each ask first |
| 13e (done; [manual] check pending) | The shared recipe page in the same tabs (decision 8): Overview, Selection, Transforms and Targets read-only, no Sharing tab, Copy in the header | [auto] a viewer of a shared recipe gets the four tabs without forms or save bars and no Sharing tab; [auto] each tab's actions are still refused for them; [auto] Copy works from every tab; [manual] open a recipe shared with a second made-up user and copy it |
| 13f (done; [manual] check pending) | Sources and Filters (ADR-0048, amendment for 13f and 13g): the Selection form split into the Sources tab (name, sources and hand-added records, DMR contacts) and the Filters tab, `/recipes/{id}/filters` (places, networks and modes, channel defaults), each a form with the save bar and the counts, posting only its own fields with the rest kept as saved; the shared page split the same way | [auto] each tab has its panels and tracked fields; [auto] each tab saves only its own fields; [auto] a bad filter comes back by its field and nothing is saved; [auto] Cancel gives the saved filters back; [auto] another user cannot see or save them; [manual] change a filter and a source, saving each, and see the counts follow |
| 13g (done; [manual] check pending) | The Edits tab (ADR-0048, amendment for 13f and 13g): the codeplug editor inside the recipe page as the tab after Targets, `/recipes/{id}/edits` with its layer tabs under the recipe's, the old `/recipes/{id}/codeplug/edit` redirecting there with its layer and zone; the Codeplug card without Edit, its note of hand edits linking to the tab at the view's layer; read-only for a shared recipe's viewer | [auto] the editor answers on the Edits tab, in the recipe's frame, after Targets; [auto] the old address redirects, keeping the layer and zone; [auto] the Codeplug card has no Edit, and its note links to the view's layer; [auto] a viewer of a shared recipe has the tab read-only; [manual] edit a channel on the Edits tab and see it in the Codeplug on Transforms |

### M14 Pattern renames

Planning (ADR-0049), from issue #77 at the owner's request (2026-12-18): the zone and channel
lists of a large recipe are too long to rename by hand in the editor, and hand edits are kept
per channel, so they don't reach channels the pool adds later. The Zones and Channels
transformers each get rules that replace regular expression patterns in the names they give,
on every preview and generation; there is no new transformer. The owner chose regular
expressions over wildcards, channel rules limited by zone and by mode, and zones renamed to
the same name kept separate. The working version is 0.4.0-SNAPSHOT.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 14a (done) | Rules in Zones and Channels (ADR-0049): a `rules` parameter in each (both 1.1.0), one `pattern => replacement` per line, run in order, `$1` groups, `(?i)`, `#` comments; Zones applies its rules to zone names after grouping, zones keeping their ids and not merging; Channels applies its rules to every channel, repeater and simplex, after the template and abbreviations and before shortening, a rule limited by mode and zone pattern as `[DMR \| FM] [zone pattern] :: pattern => replacement`; a name the rules would empty kept and warned; `RENAME_RULE`, `RENAME_UNUSED`, `RENAME_EMPTY` and `RENAME_ZONE_CLASH` report entries; the line count in each transformer's summary row. In the plugin API: `ParameterType.Text(lines)` drawn as a textarea that keeps line breaks, and `Plugin.check(params)` called by `PluginService` when values are saved | [auto] without rules both transformers give the same output as before (goldens); [auto] zone rules rename zones, keeping their ids and channels, and Scan lists names its lists by the new names; [auto] channel rules rename repeater and simplex channels in order, with `$1` groups and `(?i)`, and the result is shortened to the radio; [auto] a mode and a zone pattern each limit a channel rule, a channel in no zone not matching a zone pattern; [auto] a line without `=>`, a bad pattern or zone pattern and a missing group are refused when saving, naming the line, and nothing is saved; [auto] each rule's count, an unused rule, an emptied name and a zone name clash are reported; [auto] two zones renamed alike stay two zones and the fit makes their names unique; [auto] a hand edit of a renamed channel and a zone setting of a renamed zone still apply; [auto] the summary rows count the rules' lines; [auto] the rules field is a textarea with its saved value, line breaks kept and `\r\n` read as `\n`, and `/api/plugins` shows `lines`; [manual] write a few rules for one of your large recipes and see the Codeplug beside the chain follow; [manual] generate and see the renamed zones and channels in the radio's CPS |

### M15 Scan lists like zones

Planning (ADR-0050), from issue #78 at the owner's request (2026-12-18): scan lists should be
filtered, transformed and edited the way zones and channels are. Today the Scan lists
transformer only makes one list per zone, or none, and the editor sets a channel's list by
name. The owner chose every transform addition offered (rename rules, a zone filter, a
channel filter, more groupings), a Scan lists panel in the editor like the Zones panel, and
two steps. The working version stays 0.4.0-SNAPSHOT.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 15a (done) | The Scan lists transformer, 1.1.0 (ADR-0050, decisions 1 to 6): `mode` gains `network`, `band` and `one` (named `All`) beside `perZone` and `none`; filters on which channels are scanned: `modes` (all, DMR, FM), `zones` (a pattern on zone names; with `perZone` only those zones get a list), `include` and `exclude` (patterns on channel names), checked when saved; `rules`, scan list rules in the zone rules' syntax, lists keeping their ids and not merging; each channel scans the first list holding it; `SCAN_LIST_FILTERED`, `SCAN_LIST_NONE` and `RENAME_SCAN_LIST_CLASH` report entries, and the rules' entries with the noun "scan list"; help saying to run it after Zones and Channels | [auto] without the new parameters the output is unchanged (goldens); [auto] `network`, `band` and `one` group as the Zones transform names its zones, simplex in `Simplex`; [auto] each filter leaves channels out of every list, and they combine; [auto] with `perZone` the zone filter picks which zones get a list; [auto] a bad pattern or rule is refused when saving, naming the field and line, and nothing is saved; [auto] rules rename lists, keeping their ids, and lists renamed alike stay two lists the fit makes unique; [auto] a channel's scan list edit in the editor still finds a renamed list; [auto] the filtered count, no channel scanned, the clash and the rules are reported; [manual] on one of your large recipes, leave out Parrot and TAC channels and scan only FM, and see the Codeplug follow; [manual] generate and see the lists in the radio's CPS |
| 15b (done) | The editor's Scan lists panel (ADR-0050, decisions 7 to 12, and the amendment for 15b): the whole scan list layout stored per layer as `scanLists`; the first change folding the channels' scan list field edits into it; the grid's Scan list cell then a menu of the layout's lists, "none" and a new list; a layout applied after the zone layout, new pool channels joining their transformed list or none, gone ones leaving silently, emptied lists left out and reported; names unique, at most 32 characters, at most 1,000 lists, and a radio layer checked against its profile (no panel where the profile has no scan lists); a Scan lists panel below the Zones panel (rename, up, down, remove, add, undo) and a scan list filter with up and down within a list; read-only for a viewer; `PUT`/`DELETE .../edits/scan-lists`, with Bruno requests | [auto] an edited layout shows in the views and the generated scan lists in its order; [auto] starting a layout keeps every channel's list and clears the field edits; [auto] the cell's menu moves a channel between lists, to none and to a new list; [auto] a channel new to the pool joins its transformed list, or none, with a warning; [auto] an emptied list is left out of the codeplug but kept in the layout; [auto] a duplicate or long name, and a radio layout past its profile's limits, are refused by name; [auto] a profile without scan lists has no panel and refuses a layout; [auto] undoing the layout brings back the transformer's lists; [auto] a viewer gets the panel read-only and 404 on every change; [manual] lay out scan lists in the editor for one radio and see them in its CPS |

### M16 Editor filters

Planning (ADR-0051), from issue #79 at the owner's request (2026-12-18): on a large recipe, the
Edits tab's one Show menu is not enough to find channels, and the Zones and Scan lists panels
have no filter. The owner chose a text search, region, mode and band, and edit status filters
for the grid, a search box in each panel, and filters kept in the page's address. The
working version stays 0.4.0-SNAPSHOT.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 16a (done) | The grid's filters (ADR-0051, decisions 1 to 5): search (`q`) over name, callsign, city, talkgroup, zone and scan list; region (`region`, from the layer's channels, with `none`); mode (`mode`); band (`band`, `Bands` moved into the plugin API); status (`status`: edited, added, hidden, hidden leaving the Show menu, `zone=hidden` still read); all combined with the Show menu; one `EditorFilter` bound on every editor route and carried by every save, move and undo; read from the Edits tab's URL and pushed with each filter change, kept across layers but for zone and scan list; "*n* of *m* channels" and Clear; moves within a zone or list only when it is the only filter | [auto] each filter narrows the grid and they combine with the Show menu; [auto] the search finds a channel by name, callsign, city, talkgroup, zone and scan list, ignoring case; [auto] region offers the channels' regions and `none`; [auto] status picks edited, added and hidden channels, and `zone=hidden` still shows the hidden ones; [auto] a save, a move and an undo answer with the grid as filtered; [auto] the Edits tab opened with filters in its URL shows them set, and a filter change pushes the address; [auto] the band names are unchanged in the Zones and Scan lists transforms' goldens; [auto] no up and down buttons when another filter narrows the list; [manual] on one of your large recipes, find a town's repeaters and every FM channel of a state, edit one, and reload |
| 16b (done) | The panels' search boxes (ADR-0051, decisions 6 to 8): `zq` for Zones and `sq` for Scan lists, narrowing rows by name with "*n* of *m*", a zone's settings following its row; kept in the URL and through the panel's changes; adding clears the search | [auto] each search narrows its panel, ignoring case, and says how many of how many; [auto] a rename, a move and a removal answer with the panel still searched; [auto] adding a zone or list clears the search and shows it; [auto] the searches are read from the URL; [manual] search a few hundred zones and rename one |

### M17 Zone suffix for channel names

Planning (ADR-0052), from issue #94 at the owner's request (2026-12-19). The DM-32UV CPS needs every channel
name unique across the codeplug. Today the CPS targets make them unique by themselves
(ADR-0043). The owner wants that control in the Channels transform instead:

- every channel name on such a radio ends in its zone's 5-character code (2 for the state, 3 for the place);
- the codes are computed, and can be pinned by hand;
- the target stage renames no channels, and alerts when duplicates are left;
- a generation with any error in its report is refused.

The working version becomes 0.5.0-SNAPSHOT with 17a. 17a comes first, so the suffix exists
before the targets stop renaming.

| Step | Delivers | Exit criteria |
| ---- | -------- | ------------- |
| 17a (done; [manual] check pending) | The zone suffix in Channels, 1.2.0 (ADR-0052, decisions 1 to 6, and the amendment for 17a). In the plugin API, `ChannelNameScope` (`ANY`, `ZONE`, `CODEPLUG`) as `DeviceProfile.channelNames`, set on every target's profiles: the CPS `dm32uv` and `gd168` are `CODEPLUG`, `db25d` is `ZONE`, the qdmr ones are `ANY`. `ZoneCodes`: codes of at most 5 characters from zone names, typically a state's 2 and a place's 3 (words, initials, then consonants), unique ignoring case, pinned codes first, collisions settled in zone-id order. In Channels, `suffix` (`off`, `unique`, `always`), `suffixTargets` (the recipe targets the suffix is limited to, by commas, as `plugin/profile` or `plugin`; `TransformContext.target` passed by the radio views, editor layers and generations; each target's `plugin/profile` shown on the Targets tab) and `zoneCodes` (`zone name => CODE` lines), checked when saved. Every channel in a zone gets ` CODE` after the rules and the shortening, its name shortened to the radio's length less 6. `ZONE_CODE`, `ZONE_CODE_UNUSED`, `SUFFIX`, `SUFFIX_NO_ZONE` and `SUFFIX_NO_ROOM` report entries. The summary row shows the suffix mode and the pinned codes' line count | [auto] with `suffix` off the output is unchanged (goldens); [auto] code goldens for single-word, multi-word, camel-case, state-prefixed and numbered zone names; [auto] codes are unique, and a new zone changes only the codes of zones that collide with it; [auto] pinned codes win and an unused pin is reported; [auto] `unique` suffixes on a `CODEPLUG` profile and not on `ANY` or `ZONE` profiles, or in the common preview; `always` suffixes everywhere; [auto] a suffixed name fits the radio with its code whole; a channel in no zone and a too-short length are warned, not suffixed; [auto] a bad `zoneCodes` line (no `=>`, a bad code, a zone or code pinned twice) is refused when saving, naming the line, and nothing is saved; [auto] with radios listed, only those targets get codes: the DM-32UV CPS and not the GD-168 CPS in one recipe; a field not in target form is refused; the Targets tab shows each target's `plugin/profile`; [auto] the summary row shows the mode; [manual] turn the suffix on for your DM-32UV recipe, limited to `target-dm32uv-cps` and read the codes in its radio view; pin one you dislike |
| 17b (done; [manual] check pending) | Targets rename no channels, with an alert for duplicates; errors refuse a generation (ADR-0052, decisions 7 to 9, and the amendment for 17b; supersedes ADR-0043 for channel names). The DM-32UV CPS, GD-168 CPS and CPEditor targets keep channel names as given, made plain text only; zones, scan lists, RX group lists and talkgroups as before. Each target's `prepare` reports one `DUPLICATE_CHANNEL_NAME` error per name still repeated in its profile's scope (the codeplug, or a zone for CPEditor), ignoring case, after making names plain text. Seen in the radio's view of the Codeplug. A generation fits and prepares first, and with any `ERROR` entry, from any stage, it fails before writing: no files, a failure message with the count and the first errors, the full report kept | [auto] the three targets' goldens without tags or `~n` on channel names; [auto] a repeated name gives one error naming the count, in the radio view; [auto] a generation with an error fails, writes no files, and its run shows the message and the report; one without errors writes as before; [auto] in a recipe with two targets, the qdmr run succeeds while the CPS run is refused; [auto] names that clash only once made plain text, or only in case, are caught; [auto] CPEditor flags a name repeated within a zone and not one repeated across zones; [auto] qdmr reports nothing; [auto] with the suffix on (17a) the owner-like made-up recipe has no errors; [auto] a radio-layer rename clears the error; [manual] with the suffix off, see the alert in your DM-32UV recipe's radio view; generate and see the run refused; turn it on, generate, and import the files into the DM-32UV CPS with every zone holding its own channels |

### M2–M10

Each is broken into steps by the planning pass at its start, recorded here before
coding.

| #   | Delivers                                                                                                                                  | Exit criteria                                                                                                                                  |
| --- | ----------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------- |
| 2   | Streamed contacts: steps above (ADR-0025) | see steps 2a and 2b |
| 3   | Online feeds: steps above (ADR-0026, ADR-0027) | see steps 3a to 3f |
| 4   | Recipes and transforms: steps above (ADR-0029) | see steps 4a to 4d |
| 7   | Scrapers and RepeaterBook: steps above (ADR-0040) | see steps 7a and 7b |
| 8   | Codeplug imports: steps above (ADR-0041) | see steps 8a to 8c |
| 9   | Deployment readiness: steps above (ADR-0042) | see steps 9a and 9b |
| 10  | Codeplug editor: steps above (ADR-0045) | see steps 10a to 10e |
| 11  | A run's codeplug: steps above (ADR-0046) | see steps 11a and 11b |
| 12  | Radio-only settings: steps above (ADR-0047) | see steps 12a to 12c |
| 13  | Recipe page tabs: steps above (ADR-0048) | see steps 13a to 13g |
| 14  | Pattern renames: steps above (ADR-0049) | see step 14a |
| 15  | Scan lists like zones: steps above (ADR-0050) | see steps 15a and 15b |
| 16  | Editor filters: steps above (ADR-0051) | see steps 16a and 16b |
| 17  | Zone suffix for channel names: steps above (ADR-0052) | see steps 17a and 17b |

### 12.1 Backlog (unscheduled)

- AnyTone D878UV/D578UV CPS CSV target and OpenGD77 CPS CSV target (no owned radio to
  validate against).
- Interactive CSV column mapping (the qdmr YAML, AnyTone CSV and CHIRP CSV imports moved
  to M8).
- TGIF talkgroups; pool map view.
- Local Authelia (or another OIDC provider) in `docker/dev` to exercise the real login
  path off the homelab.
- More radio-only channel settings beyond M12's four (scan options, VOX, APRS, talkaround
  and the like), as targets need them (ADR-0047).

### 12.2 Definition of done (every step)

- `./gradlew build` green; every [auto] criterion has a test.
- Conventions hold: new features and plugins have `@Configuration`, `*Datafill`,
  `*Service`, controllers, `*HealthIndicator`, `*InfoContributor`; no `@Component` or
  `@Service`; MIT header on every new file.
- User-owned data is owner-scoped and tested.
- New design choices have an ADR; this plan reflects what was built (status column,
  step rows, any changed section).
- The PR description lists the [manual] checks for the owner.
- Every REST and actuator endpoint added or changed in the step has a request in the
  Bruno collection (`bruno/dmr-codeplug-generator/`), in Bruno's YAML format, using
  the environment variable `dmr_codeplug_generator_url`.

### 12.3 Owner actions outside the code

- Apply for RepeaterBook API access (personal, non-commercial; ADR-0004) well before
  M7.
- Register the app as an OIDC client in the homelab Authelia (M0, step 0b).
- Find and install the CPS for the GD-168 and DB25-D (M5).

## 13. Risks

| Risk                                                                | Likelihood | Impact | Mitigation                                                                                     |
| ------------------------------------------------------------------- | ---------- | ------ | ---------------------------------------------------------------------------------------------- |
| Source terms restrict storage or redistribution (RepeaterBook does) | High       | High   | storage policies, attribution, apply for API access early                                      |
| CPS import formats change between CPS versions                      | High       | Medium | target plugins versioned per CPS version; golden tests                                         |
| GD-168 or DB25-D CPS has no usable import format                    | Medium     | Medium | researched (ADR-0030): the GD-168 has qdmr and its CPS's AnyTone CSV set; the DB25-D gets CPEditor `.json`, so it depends on CPEditor's file format staying readable |
| Contacts list size stresses memory or time                          | Medium     | Medium | streaming end to end, filters applied before writing                                           |
| Scrapers break when sites change                                    | High       | Low    | isolate per plugin, health indicator flags failures, keep last good data                       |
| Same repeater from several sources, slightly different              | High       | Medium | merge rules of §6.2, provenance shown in UI                                                    |
| Device limits silently corrupt a codeplug                           | Medium     | High   | fit-to-device step, every change in the report                                                 |

## 14. Decisions

All decisions raised in planning are settled. New ones get an ADR when settled.

| #   | Question                                                          | Decision                                                                               | ADR              |
| --- | ----------------------------------------------------------------- | -------------------------------------------------------------------------------------- | ---------------- |
| D1  | htmx controllers vs the `@RestController` rule                    | `*ViewController` (`@Controller`) for HTML, `*Controller` (`@RestController`) for REST | `CONVENTIONS.md` |
| D2  | Plugin mechanism                                                  | Gradle modules + Spring auto-configuration                                             | 0001             |
| D3  | Does "never stored" allow a transient cache of the contacts file? | yes: shared file cache, 6 h TTL, never in the database                                 | 0003             |
| D4  | Authentication                                                    | OIDC with Authelia as provider; form login only in dev/local                           | 0005             |
| D5  | Audience and hosting                                              | personal: owner and a few friends, homelab, non-commercial                             | 0004             |
| D6  | First physical radios to validate against                         | Baofeng DM-32UV (via qdmr), Radioddity GD-168, Radioddity DB25-D                       | 0006             |
| D7  | Where the application module lives                                | root `src/`, per `STACK.md`                                                            | 0007             |
| D8  | Pool model, units and merge rules                                 | §4.1, §6.1, §6.2                                                                       | 0008             |
| D9  | Recipe storage                                                    | one JSONB `spec` column, validated against plugin descriptors                          | 0009             |
| D10 | Generation execution and artifacts                                | async on virtual threads, SSE progress, ZIP on a volume, JSON + HTML report            | 0010             |
| D11 | How transforms get repeater metadata; where TG expansion lives    | filtering in selection; candidate set; core expansion step; transforms IR to IR        | 0011             |
| D12 | Pool gaps: TG ownership, plans, tones, uploads, source deletion   | owner-scoped TGs, per-source plans, text tones, uploads as snapshots, cascade delete   | 0012             |
| D13 | First-codeplug expansion rules and defaults                       | per-record rules, high power, wide FM, RX list per repeater, refuse without profile    | 0013             |
| D14 | Plugin API supporting types, ids, plugin libraries                | `SourceHttp`, shared report types, `ArtifactSink`, content-derived ids, own YAML writer | 0014             |
| D15 | How contacts reach qdmr radios                                    | call-sign DB JSON file in the ZIP for `dmrconf write-db`; research at M2 start         | 0015             |
| D16 | Plugin registry behaviour; where shared build logic lives         | duplicate ids fail startup, required plugins drive health; included `build-logic/` build | 0016             |
| D17 | How login modes, accounts and local login are built            | property-selected modes, startup guard, lazy OIDC discovery, 403 for non-operators   | 0017             |
| D18 | Parameter value rules; plugin API details left open in §5.5      | text values, all errors at once, unknown keys refused, self-checking IR, `TargetContext` | 0018             |
| D19 | How the pool merges and how upload runs work                     | `JdbcClient` SQL, synchronous uploads, retirement per source record, higher priority wins | 0019             |
| D20 | How the homelab console UI is ported to JTE and htmx 4           | same WebJars, copied frame CSS/JS, `noSwap` 4xx/5xx, CSRF header, view-only dashboard | 0020             |
| D21 | How CPEditor codeplugs are read, and how source settings are edited | one plugin for JSON and CSV; repeaters by frequency pair and place; majority value with a warning; `skipZones`; forms rendered from parameter specs | 0021             |
| D22 | How pool edits are kept and applied                               | per-user edit layer over merged rows, overlaid in SQL for lists; a plan edit is a whole plan; hand-added rows are `manual` and never matched | 0022             |
| D23 | How the qdmr target writes its YAML | version 0.15.1; qdmr's short ids in IR order; only needed keys, the rest qdmr's defaults; every name quoted; zones fill list A; contacts reported, not written | 0023 |
| D24 | Minimal recipes and generation runs | `recipe` and `generation` features; selection in the catalog; spec v1 selection fields; names `<repeater> <talkgroup>` until transform-core; SSE progress with a slow poll fallback; ZIP per run, daily purge | 0024 |
| D25 | How contacts are fetched, filtered and written for qdmr | RadioID `user.csv` cached by the `contacts` feature; plugins parse a declared download; recipe filters with device caps; `callsign-db.json` + README in the ZIP; User-Agent with the repo URL | 0025 |
| D26 | How online feeds run, and who manages shared sources | core `SourceHttp` with the §7 User-Agent; admin-only shared sources; Run now and cron schedules (daily 06:00 UTC); BrandMeister talkgroups and RadioID repeaters by country | 0026 |
| D27 | How places and networks are normalized | ISO 3166-1 countries; ISO 3166-2 regions for the US and Canada; network aliases; at ingest, in filters, and once for existing data | 0027 |
| D28 | One recipe, several radios; removing a generation | A recipe has one or more targets; Generate starts one generation per target; the owner deletes finished generations (steps 3e, 3f) | 0028 |
| D29 | Fitting a codeplug to its radio; the first transforms | fit to device is a core step after the transforms, cutting and splitting in a fixed order with every change reported; full DM-32UV limits; `transform-core` with Zones, Names, Scan lists, Order; Transforms card in the recipe editor; power, bandwidth, network and mode in recipes | 0029 |
| D30 | Targets for the owner's other radios | GD-168 through qdmr (`d168uv`) and its CPS's AnyTone CSV set; DB25-D through CPEditor `.json` from an uploaded base; a DM-32UV CPS CSV target; per-target settings in recipes | 0030 |
| D31 | RadioFoundry firmware | A qdmr profile `radiofoundry` with the Codeplug Editor's limits; contacts as a RadioID `user.csv` | 0031 |
| D32 | Seeing a recipe's codeplug before generating | the codeplug before device fitting, from the same select, expand and transform code as a generation; a Codeplug card on the recipe page with a row budget; `GET /api/recipes/{id}/codeplug` | 0032 |
| D33 | The GD-168 CPS CSV set | the export's form and `.LST` numbers; channel defaults from the export; Low, Middle, High, Turbo; an optional base export carries the settings files | 0033 |
| D34 | The DB25-D CPEditor codeplug | the base `.json` with its contacts, RX groups, scan lists and zones replaced and every other setting kept; 2000 contacts shared with talkgroups; names of 10; low and high power | 0034 |
| D35 | Sharing and the admin screens | imports and recipes shared read-only with named users; shared recipes viewed and copied, not generated from; Users, Schedules, Retention and Plugins pages for admins; plugins on and off at runtime | 0035 |
| D36 | How the admin pages are built | a view-only `admin` feature; one SQL query for users and their counts; `ROLE_ADMIN` for `/admin` and `/api/admin`; next runs from cron; last purge kept in memory; ZIPs counted on disk | 0036 |
| D37 | How plugins are switched on and off | `plugin_setting` kept in memory; one `isEnabled` check; off plugins not offered for new use but kept where used; scheduled runs recorded `SKIPPED`; Run now, uploads and generations refused with 409; required plugins cannot be switched off | 0037 |
| D38 | How shared imports are seen | `source_share` by username; the user sees a shared row as the shared source's own record under their own edits, never the owner's merge, edits or other imports; one source visibility rule; read-only with run history | 0038 |
| D39 | How shared recipes are seen and copied | `recipe_share` by username; reading uses the viewer's own or shared recipe, every change and generation only their own (404); a separate read-only page with the Codeplug from the viewer's pool; Copy takes everything but uploaded files and unseen sources, and lists what it left out | 0039 |
| D40 | The NEDECN scraper | `source-nedecn`: index table plus one page per repeater, jsoup; robots.txt obeyed each run, one request at a time with a pause; `*` lines are `DYNAMIC`; no trustee contact details kept; a missing index fails the run and keeps the last good data | 0040 |
| D41 | Codeplug imports | ADR-0021's channel grouping moves into `pluginapi.codeplug` and serves every codeplug import; `source-qdmr-import`, `source-anytone-import` (a ZIP of the CPS export) and `source-chirp-import` (analog); each checked by reading back its target's output; RX group lists not read | 0041 |
| D42 | Releases for a separate deployment | versioned images pushed by a local release script to a private GHCR package; `docker/prod` pulls a tag; `docs/DEPLOYMENT.md` is the contract for the owner's deploy repository | 0042 |
| D43 | Repeated channel names in targets that link records by name (issue #50) | the DM-32UV and GD-168 CPS tell a repeated channel name apart by its zone's name (`Parrot NH BrkMtn`), the first keeping it plain; the DB25-D needs channel names unique only within a zone; `~2` only as a last resort | 0043 (superseded by 0052 for channel names) |
| D44 | Seeing the codeplug in its other forms before generating | a view menu on the Codeplug card: raw (after expansion), common (after the transforms, the default) and each of the recipe's radios (fitted, and prepared by its target's new `prepare`); `?view=` on the card and the API | 0044 |
| D45 | A codeplug editor | edits kept per recipe in layers, common (after the transforms) and per radio (after the fit, then fitted again), replayed over the pool; channel fields, hidden and added channels, a whole zone layout; unused edits kept and reported; a page of its own; part of a shared or copied recipe; a radio layer's `settings` reserved for radio-only options | 0045 (amended for 10a, 10b, 10c, 10c2, 10d and 10e, proposed) |
| D46 | A finished generation's codeplug on its page | the run keeps its target-prepared codeplug's tables as `codeplug.json` beside its report, not in the ZIP, with the run's lifetime; `GET /api/generations/{id}/codeplug`; a Codeplug card on the run's page sharing the recipe card's tables | 0046 |
| D47 | Radio-only channel settings | targets declare channel settings as parameter specs with today's values as defaults; values set for the radio, a zone or a channel in the radio layer, the narrower winning, read by the writer through its context; power in the radio's levels, RX only, TX admit and squelch first; edited in the editor's radio tabs; radio-wide options stay on the recipe page | 0047 |
| D48 | How the recipe page is edited | tabs, each its own URL, in pipeline order (Overview, Sources, Filters, Transforms, Targets, Edits, Sharing), server-drawn and boosted; a short New recipe page (name and targets) opening the new recipe's Selection tab; one form with fields to save per tab, ending in a sticky save bar, with a small guard for unsaved changes; Selection in sections with its counts; transform steps and targets edited one at a time; the target list in the Targets tab, saved at once; the shared page in the same tabs, read-only | 0048 |
| D49 | Pattern-based renames of zones and channels (issue #77) | a `rules` parameter in the Zones and Channels transformers, no new transformer; `pattern => replacement` per line as Java regular expressions, run in order; a channel rule limited by mode and zone pattern before `::`; zones keep their ids and are not merged; one report entry per rule; `ParameterType.Text(lines)` and `Plugin.check(params)` in the plugin API | 0049 |
| D50 | Scan lists filtered, grouped, renamed and edited like zones (issue #78) | the Scan lists transformer (1.1.0) gains `network`, `band` and `one` groupings, filters by mode, zone pattern and channel name patterns, and scan list rules in the zone rules' syntax, lists keeping their ids; the editor gains a whole scan list layout per layer like the zone layout, which takes over the channels' scan list field edits; emptied laid-out lists are left out | 0050 (proposed) |
| D51 | Filters on the codeplug editor (issue #79) | the grid gains search, region, mode, band and edit status filters combined with the Show menu, in one `EditorFilter` carried by every editor request and kept in the Edits tab's address; the Zones and Scan lists panels gain name searches; `Bands` moves into the plugin API | 0051 (proposed) |
| D52 | Unique channel names on radios that need them (issue #94) | the Channels transform (1.2.0) can add each zone's code (at most 5 characters, computed, pinnable) to every channel name, on radios whose profile needs unique names or on every radio; profiles declare `channelNames` (`ANY`, `ZONE`, `CODEPLUG`); targets rename no channels and report each duplicate left as an error; a generation with any error is refused, writing nothing; supersedes D43 for channel names | 0052 |
