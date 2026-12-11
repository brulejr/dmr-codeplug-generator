# Local provisioning

The application in a container, with PostgreSQL, as close to production as a
workstation gets without Traefik and Authelia.

```bash
./scripts/bootstrap.sh
./gradlew bootJar
docker compose -f docker/local/compose.local.yaml --env-file .env up -d --build
```

The application is on http://localhost:6480 (`APP_PORT` in `.env` to change it).

It runs with the `local-login` profile: log in with the form as `operator` or `admin`,
with the passwords `LOCAL_OPERATOR_PASSWORD` and `LOCAL_ADMIN_PASSWORD` from `.env`
(re-run `scripts/bootstrap.sh` if they are missing). Authelia is not involved.

It shares its PostgreSQL data with `docker/dev`, and replaces the development
containers rather than running beside them. Stop a copy running in the IDE first if it
does scheduled or background work, so the two do not both do it.

To stop: `docker compose -f docker/local/compose.local.yaml --env-file .env down`.
