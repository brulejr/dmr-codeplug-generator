# DMR Codeplug Generator

Kotlin · Spring Boot · htmx · JTE · PostgreSQL · Docker

Graduated from the `bootstrap-ham-appl` planning workspace on 2026-12-07. The plan and
architecture decisions live in [`docs/`](docs/PLAN.md).

## Requirements

- JDK 25 (Gradle downloads it automatically through the toolchain resolver if missing)
- Docker with Compose (PostgreSQL for development, Testcontainers for tests)

## Run

```bash
./scripts/bootstrap.sh          # once: database settings and passwords into .env
docker compose up -d            # PostgreSQL, from docker/dev
./gradlew bootRun               # the application, on http://localhost:6480 (dev profile)
./gradlew test                  # unit + Testcontainers integration tests
```

`bootRun` uses the `dev` profile unless `SPRING_PROFILES_ACTIVE` says otherwise: live
template reload, and form login as `operator` or `admin` with the passwords
`LOCAL_OPERATOR_PASSWORD` and `LOCAL_ADMIN_PASSWORD` from `.env`. Production logs in
through Authelia over OIDC (see [`docker/prod/README.md`](docker/prod/README.md)).

### Trying the API

A [Bruno](https://www.usebruno.com/) collection lives in
[`bruno/dmr-codeplug-generator/`](bruno/dmr-codeplug-generator). Open that folder in
Bruno and pick the `LOCAL` environment (`http://localhost:6480`). Requests log in with
HTTP Basic as `operator`, using the password `scripts/bootstrap.sh` copies into the
collection's own `.env`. It has a request for
every REST and actuator endpoint; each step that adds or changes one updates it. File
uploads are the exception: import a CSV through the source's page, or with
`curl -u operator:<password> -F file=@docs/samples/sample-repeaters.csv
http://localhost:6480/api/sources/<id>/uploads`.

Docker is set up for three ways of running it, each in its own folder under
[`docker/`](docker/README.md):

| Folder | Use |
| --- | --- |
| `docker/dev/` | Development in the IDE: Docker runs only the support services (PostgreSQL) |
| `docker/local/` | The application and its dependencies in Docker on a workstation |
| `docker/prod/` | Production, deployed by Ansible behind Traefik and Authelia |

## Layout

```
src/main/kotlin/io/brulejr/
├── DmrCodeplugGeneratorApplication.kt
├── account/              # accounts, roles from Authelia groups, profile page
├── catalog/              # the pool: merging source records, the pool browser
├── dashboard/            # the start page
├── ingest/               # sources, upload runs and their history
├── plugin/               # plugin registry, parameter checks: health, info, /api/plugins
├── security/             # login: OIDC (Authelia) or local form login
└── web/                  # layout support, error pages
build-logic/              # Gradle convention plugins shared by all projects
plugin-api/               # the plugin contract; Kotlin standard library only
plugins/                  # one Gradle subproject per plugin (see plugins/README.md)
src/main/jte/             # JTE templates (.kte)
src/main/resources/db/migration/       # Flyway migrations
src/main/resources/static/assets/   # console.css, console.js, favicon (the homelab console frame, ADR-0020)
docker/                   # Dockerfile, initdb, and dev/ local/ prod/ compose files
scripts/bootstrap.sh      # writes .env (gitignored) with the database settings
bruno/                    # Bruno collection for the REST and actuator endpoints
docs/                     # PLAN.md, ADRs, research notes, samples/ (made-up test files)
.claude/                  # CLAUDE.md + CONVENTIONS.md for Claude Code
```

## License

MIT, see [`LICENSE`](LICENSE). Every source file starts with the license block.
IntelliJ adds it to new files through the copyright profile in `.idea/copyright/`, and
**Code → Update Copyright** adds it to any file that lacks it.
