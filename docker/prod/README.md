# Production

The application and PostgreSQL on one Docker host, deployed by Ansible, behind Traefik
and Authelia.

```bash
./gradlew bootJar
docker compose -f docker/prod/compose.prod.yaml --env-file <env file> up -d --build
```

## Publishing it

The application has no login of its own, so it must only be reachable through Traefik,
which sends every request through Authelia first:

- publish it on loopback (`APP_BIND_IP=127.0.0.1`, the default) and route Traefik to
  the container over the shared Docker network. The app joins `DOCKER_NETWORK`
  (default `homelab`, which must already exist) as `dmr-codeplug-generator` (`APP_CONTAINER_NAME`);
  PostgreSQL stays on the stack's own network;
- add it to `edge_apps` with `sso`, which turns into an Authelia access rule, e.g.

  ```yaml
  - name: dmr-codeplug-generator
    namespace: "homelab"
    fqdn: "dmr-codeplug-generator.example.org"
    backend_url: "http://dmr-codeplug-generator:8080"
    sso:
      groups: [homelab_admins]
  ```

The application honours Traefik's `X-Forwarded-*` headers
(`server.forward-headers-strategy: framework`), so redirects use https and the public
host name.

## Environment

| Variable | Required | |
| --- | --- | --- |
| `POSTGRES_DB`, `POSTGRES_ADMIN_PASSWORD`, `POSTGRES_APP_USERNAME`, `POSTGRES_APP_PASSWORD` | yes | The database, as `scripts/bootstrap.sh` generates them |
| `POSTGRES_PORT` | | PostgreSQL's port on the host's loopback; default 5432 |
| `APP_VERSION` | | The image tag; default `latest` |
| `APP_BIND_IP`, `APP_PORT` | | Where the app is published on the host; default `127.0.0.1:8080` |
| `DOCKER_NETWORK` | | Traefik's shared network, joined by the app; default `homelab` |
| `APP_CONTAINER_NAME` | | The name Traefik reaches it by; default `dmr-codeplug-generator` |

Any other setting can be given by its full property name in upper case, e.g.
`APP_HOME_GREETING=Hello`.
