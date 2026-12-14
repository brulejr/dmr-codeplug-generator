# DMR Codeplug Generator

Kotlin / Spring Boot 4 / htmx / JTE / PostgreSQL / Docker application.

- **The plan is the source of truth:** `docs/PLAN.md`, with decisions in `docs/adr/`.
  Read it before starting any task.
- **Work one milestone step at a time** (PLAN.md §12). Each step (`0a`, `1b`, ...) is
  its own branch (`m<step>-<short-name>`, e.g. `m1b-csv-import`) and pull request. A
  milestone without steps yet gets them in a planning pass first, written into PLAN.md
  before any code.
- **Start each step with a plan.** Re-read its row and the sections it touches, list
  anything the plan leaves open, and propose answers. Ask the owner only about choices
  that are theirs (scope, priorities, things outside the repo); decide the rest and
  record it in an ADR.
- **Done means PLAN.md §12.2.** Every [auto] exit criterion has a test; the PR
  description lists the [manual] checks for the owner under "Manual checks". Update the
  step's row and the milestone's status in PLAN.md in the same change.
- **Record decisions.** When an open decision in PLAN.md §14 is settled, or you make a
  design choice the plan does not cover, add an ADR in `docs/adr/` (copy
  `0000-template.md`) and record it in PLAN.md §14. ADRs drafted without the owner's
  input stay `proposed` until the owner accepts them.
- **License headers.** The project is MIT licensed (`LICENSE`). Every new source file
  (Kotlin, Gradle scripts, JTE templates, SQL, shell, CSS, Dockerfile) starts with the
  same MIT block as the existing ones, in that file's comment syntax, after any shebang
  or `# syntax=` line.
- The `account` and `plugin` features show the conventions in practice (the `home` sample
  was removed in step 0b).

## Commands

- Build and test: `./gradlew build` (tests need Docker for Testcontainers)
- Run: `./scripts/bootstrap.sh` once, `docker compose up -d` (PostgreSQL from
  `docker/dev/`), then `./gradlew bootRun`
- Container: `./gradlew bootJar`, then
  `docker compose -f docker/local/compose.local.yaml --env-file .env up -d --build`
- Release: set the version in `gradle.properties`, merge, then on a clean `main` run
  `scripts/release.sh` (`--check`, `--dry-run`); it pushes the image to the private GHCR
  package and the `v<version>` tag only after asking (ADR-0042). The owner runs it.
- Docker files live in `docker/`: `dev/` (support services for the IDE), `local/` (the
  whole stack on a workstation), `prod/` (Ansible, behind Traefik and Authelia). Keep
  the services they share in step; see `docker/README.md`.

## Conventions

These are binding for all code in this repository:

@CONVENTIONS.md
