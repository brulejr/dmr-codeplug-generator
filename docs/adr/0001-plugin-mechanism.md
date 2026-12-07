# ADR-0001: Plugins as Gradle modules registered through Spring auto-configuration

- Status: accepted (2026-12-07)
- Date: 2026-12-06

## Context

The app needs plugins at three points: sources, transforms and targets. Plugins must
follow `CONVENTIONS.md` (explicit `@Bean` wiring, own `@Configuration`, `*Datafill`,
health and info). Plugins are written by us, not third parties, at least initially.

## Decision

Each plugin is a Gradle module depending only on `plugin-api`. It ships one
`@Configuration` class that declares its beans with `@Bean`, listed in
`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.
It is gated by `@ConditionalOnProperty("dmr.plugins.<id>.enabled")`. The app depends on
the plugin modules it ships with and collects plugins as `List<SourcePlugin>` and so on.

## Consequences

- Plain Spring, plain Gradle, full IDE support, no classloader isolation issues.
- Adding a plugin means a rebuild and a new image. Acceptable while plugins are ours.
- Because plugins only see `plugin-api` and register through auto-configuration, a
  plugin jar could later be dropped onto the classpath (`loader.path`) without code
  changes.

## Alternatives considered

- **PF4J** runtime-loaded plugins with isolated classloaders: worth it only if third
  parties write plugins or plugins must be added without redeploying.
- **Single module with packages**: simplest, but no enforced boundary between core and
  plugins.
