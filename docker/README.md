# Docker

Everything for running dmr-codeplug-generator in containers lives here, one directory per way of
running it:

| Directory | Use | What runs in Docker |
| --- | --- | --- |
| [`dev/`](dev/README.md) | Development in the IDE | The support services only: PostgreSQL |
| [`local/`](local/README.md) | Local provisioning | The application and PostgreSQL |
| [`prod/`](prod/README.md) | Production, deployed by Ansible behind Traefik and Authelia | The application and PostgreSQL |

Shared by all three:

| Path | |
| --- | --- |
| `Dockerfile` | The application image. It packages the jar Gradle built (`./gradlew bootJar`); it does not build it. |
| `Dockerfile.dockerignore` | Keeps everything but that jar out of the build context, which is the repository root. |
| `postgres/initdb/` | Runs on PostgreSQL's first start: creates the application's role and schema. |

Releases of the image are built and pushed by `scripts/release.sh` (ADR-0042); `prod`
pulls them by version from the private GHCR package.

Settings and secrets live in `.env` at the repository root, written by
`scripts/bootstrap.sh` and gitignored. Every compose file is run from the repository
root and names the env file explicitly, because Compose looks for `.env` next to the
compose file, which here would be the wrong directory:

```bash
docker compose -f docker/<usage>/compose.<usage>.yaml --env-file .env <command>
```

For `dev`, `scripts/bootstrap.sh` sets `COMPOSE_FILE` in `.env`, so plain
`docker compose up -d` from the repository root works too.

`dev` and `local` share the project name `dmr-codeplug-generator` and so the same volume: `local`
runs the development data with the application added, rather than starting a second
copy.
