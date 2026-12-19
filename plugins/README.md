# Plugins

One Gradle subproject per plugin (ADR-0001, PLAN.md §5.4):

- `source-csv-import`: the documented CSV format (PLAN.md §6.4), a small example of the
  layout below.
- `source-cpeditor-import`: CPEditor's own files for Radioddity radios, the JSON codeplug
  and the CSV channel export, grouped into repeaters with talkgroup plans by
  `pluginapi.codeplug` (ADR-0021, ADR-0041).
- `source-qdmr-import`: a qdmr YAML codeplug, as qdmr or `dmrconf read` saves it, through
  the shared channel grouping of `pluginapi.codeplug` (ADR-0021, ADR-0041).
- `source-anytone-import`: a ZIP of an AnyTone CPS CSV export folder, such as the GD-168
  CPS's; columns found by header name, through the same channel grouping (ADR-0041).
- `source-chirp-import`: a CHIRP CSV export, analog only: FM repeaters and simplex channels
  with their tones, through the same channel grouping (ADR-0041).
- `source-radioid-contacts`: RadioID's public user list (`user.csv`), streamed from the
  shared contact cache with country, region and limit filters (ADR-0025).
- `source-nedecn`: the first scraper, reading nedecn.org's repeater index and each
  repeater's page for its talkgroup plan, politely (robots.txt, a pause between pages;
  ADR-0040).
- `target-qdmr`: the codeplug as qdmr 0.15.1 YAML, for qdmr or `dmrconf` to write to any
  radio qdmr supports (ADR-0023).
- `transform-core`: the core transforms run by a recipe's transform chain; so far
  `transform-zones` (zones by site, city, region, network or band, renamed by pattern),
  `transform-names` (channel names from templates, renamed by pattern), `transform-scan-lists`
  (scan lists per zone, network or band, filtered and renamed by pattern) and `transform-order`
  (stable sorting) (ADR-0029, ADR-0049, ADR-0050).

To add one, `plugins/<id>/`:

- `<id>` is the plugin id, e.g. `target-qdmr`.
- `build.gradle.kts` applies `dmr.spring-conventions` and depends on `:plugin-api`
  (plus Spring Boot autoconfigure and actuator), never on the application.
- Code lives in `io.brulejr.plugins.<kind>.<name>`, with its own `@Configuration`,
  `*Datafill` (prefix `dmr.plugins.<id>`), `*HealthIndicator` and `*InfoContributor`,
  gated by `@ConditionalOnProperty("dmr.plugins.<id>.enabled", matchIfMissing = true)`.
- The configuration is listed in
  `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.
- `settings.gradle.kts` gets `include("plugins:<id>")`, and the root `build.gradle.kts`
  gets `implementation(project(":plugins:<id>"))`.
