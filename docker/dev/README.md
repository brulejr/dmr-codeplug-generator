# Development services

PostgreSQL for an application running in the IDE.

```bash
./scripts/bootstrap.sh     # once: passwords into .env, COMPOSE_FILE pointing here
docker compose up -d       # from the repository root
./gradlew bootRun          # the application, on http://localhost:6480
```

| Service | Host port | |
| --- | --- | --- |
| PostgreSQL | `POSTGRES_PORT`, default 5432, on loopback | Database, role and schema `dmr_codeplug_generator` |

The application reads `.env` itself (`spring.config.import` in `application.yml`), so
`bootRun` and an IDE run configuration need nothing exported, as long as they run from
the repository root (IntelliJ's default for this project).

For live template reload, run with `SPRING_PROFILES_ACTIVE=dev`.

To start from an empty database: `docker compose down -v`.
