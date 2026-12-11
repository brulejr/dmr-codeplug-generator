# ADR-0016: Plugin registry and shared build logic (step 0a)

- Status: accepted (2026-12-11)
- Date: 2026-12-10

## Context

Step 0a adds `plugin-api` as a subproject and a `plugin` feature that collects plugins.
ADR-0007 left open whether shared build logic goes in `buildSrc/` or an included
`build-logic/` build. The plan did not say what the registry does with bad or missing
plugins, nor how much of the plugin API exists before step 1a.

## Decision

- **Build logic** is an included build, `build-logic/`, with two convention plugins:
    - `dmr.kotlin-conventions`: Java toolchain, Kotlin compiler options, JUnit 5,
      Kotest assertions and MockK. Used by `plugin-api`.
    - `dmr.spring-conventions`: the above plus Kotlin's Spring compiler plugin. Used by
      the application and, from M1, by plugin modules.

    `build-logic` puts the Kotlin Gradle plugins on the classpath, so every project gets
    the catalog's Kotlin version. The compiler emits type-use annotations
    (`-Xemit-jvm-type-annotations`), so Bean Validation sees constraints on collection
    elements in a `*Datafill`.

- **`plugin-api` is checked:** its `check` task fails if its runtime classpath holds
  anything beyond the Kotlin standard library (§5.4).
- **0a's plugin API is the minimum:** `Plugin`, `PluginKind` and `PluginDescriptor` with
  id, version, kind, name and description. A descriptor rejects ids that are not
  lower-case hyphenated words. Step 1a adds parameters and terms.
- **The registry** (`PluginService`) collects every `Plugin` bean, possibly none, and
  fails startup if two share an id.
- **Required plugins:** `dmr.plugin.required` lists plugin ids that must be loaded. The
  plugin health indicator is DOWN while one is missing, which catches a plugin disabled
  by mistake. Default: none.
- **Exposure:** `/actuator/info` lists `plugins` (id, version, kind, name), health shows
  counts by kind, and `GET /api/plugins` returns the descriptors.

## Consequences

- Subprojects share one set of build settings and cannot drift.
- A duplicate plugin id cannot reach a running instance.
- Health can only check plugins that are expected; an operator lists them in
  `dmr.plugin.required` for the deployment.

## Alternatives considered

- **`buildSrc/`:** simpler, but any change to it invalidates the whole build's cache,
  and it is the older Gradle pattern.
- **Copy the settings into each subproject:** a few lines now, but drifts as plugins are
  added.
- **Health DOWN when no plugins are loaded:** wrong for 0a, which has none by design.
