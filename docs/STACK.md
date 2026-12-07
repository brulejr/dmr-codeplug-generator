# Shared Stack Baseline

Every project starts from this baseline. A project's plan may deviate, but must say
why in an ADR. Exact versions are pinned in `templates/skeleton/gradle/libs.versions.toml`
(as of 2026-12-06: Spring Boot 4.2.0, Kotlin 2.4.21, JTE 3.2.5, htmx 4.0.2, Gradle 9.9.3).

## Runtime and language

| Concern | Choice | Notes |
|---|---|---|
| JVM | Java 25 (LTS) | Eclipse Temurin base images |
| Language | Kotlin 2.x (current stable) | Spring Boot 4 baseline is Kotlin 2.2+ |
| Framework | Spring Boot 4.x (current GA) | Spring Framework 7, Jakarta EE 11 |
| Build | Gradle, Kotlin DSL, version catalog (`gradle/libs.versions.toml`) | multi-module when a project has plugins |
| Persistence | PostgreSQL + Flyway | Spring Data JDBC by default; JPA only if an ADR justifies it |
| Web UI | htmx 4.x + server-rendered HTML | JTE templates (`.kte`, type-safe Kotlin); htmx served from its WebJar |
| CSS | Plain CSS or Pico.css | no Node build step unless an ADR justifies it |
| Security | Spring Security; OIDC login when multi-user | form login acceptable for single-user tools |
| Observability | Actuator (health, info, metrics), structured JSON logs | per-feature health + info, see CONVENTIONS.md |
| Tests | JUnit 5, Kotest assertions, MockK, Testcontainers | Testcontainers for Postgres and HTTP fakes |

## Conventions

`.claude/CONVENTIONS.md` is binding: feature packages, one `@Configuration` + `*Datafill` +
`*Service` + `*Controller` + `*HealthIndicator` + `*InfoContributor` per feature,
explicit `@Bean` wiring, no `@Component`/`@Service`.

### htmx controllers

Decided 2026-12-06 and recorded in `CONVENTIONS.md`: HTML views (pages and htmx
fragments) are served by a `*ViewController` annotated `@Controller`, returning JTE
views. Traditional REST endpoints stay in a `*Controller` annotated `@RestController`.

## Packaging and delivery

- One Docker image per deployable, from `docker/Dockerfile`. Gradle builds the boot jar
  (`./gradlew bootJar`, fixed name `<project>.jar`); the Dockerfile only packages it
  into `eclipse-temurin:25-jre` as layers, with `docker/Dockerfile.dockerignore` admitting
  nothing but that jar.
- All Docker files live under `docker/`, one folder per way of running the application:
  - `docker/dev/`: development in the IDE. Docker runs only the support services
    (PostgreSQL); the application runs from the IDE or `./gradlew bootRun`.
  - `docker/local/`: local provisioning. The application and its dependencies in
    Docker on a workstation, sharing `dev`'s data volume.
  - `docker/prod/`: production. The application and its dependencies deployed by
    Ansible, published on loopback and reached by Traefik over the shared Docker
    network, behind Authelia.
- PostgreSQL's superuser is for administration only. `docker/postgres/initdb/` creates
  the application's own role, owning a schema of the same name, on the first start.
- `scripts/bootstrap.sh` writes the database settings and generated passwords to `.env`
  (gitignored) and sets `COMPOSE_FILE` to `docker/dev`, so `docker compose up -d` works
  from the repository root. The application imports `.env` itself in development.
- Configuration only through `*Datafill` classes bound from `application.yml` and
  environment variables; secrets only via environment or Docker secrets.
- Health check in the Dockerfile hits `/actuator/health`.

## Repository shape at graduation

```
<project>/
├── docs/            # PLAN.md and adr/ moved here from bootstrap-ham-appl
├── src/             # the Spring Boot application: main/ and test/
├── <plugin-api>/    # only for projects with a plugin framework
├── plugins/         # one Gradle module per plugin
├── gradle/libs.versions.toml
├── docker/          # Dockerfile, postgres/initdb, dev/ local/ prod/ compose files
├── scripts/         # bootstrap.sh: writes .env
└── .claude/         # CLAUDE.md (imports CONVENTIONS.md, points at docs/PLAN.md)
```
