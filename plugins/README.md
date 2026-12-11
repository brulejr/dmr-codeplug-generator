# Plugins

One Gradle subproject per plugin (ADR-0001, PLAN.md §5.4). The first is
`source-csv-import` (PLAN.md §6.4), a small example of the layout below.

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
