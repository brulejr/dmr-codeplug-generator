# Production

The application and PostgreSQL on one Docker host, behind Traefik and Authelia. The
owner's deployment repository runs it (ADR-0042); this compose file is the reference it
follows. The application image is a release built by `scripts/release.sh` and pulled by
version from the private GHCR package:

```bash
docker login ghcr.io -u <github user>   # a token that may read packages
APP_VERSION=0.1.0 docker compose -f docker/prod/compose.prod.yaml --env-file <env file> up -d
```

## Publishing it

The application does its own login, as an OIDC client of Authelia (ADR-0005), so its
Traefik route has **no** Authelia forward-auth middleware:

- publish it on loopback (`APP_BIND_IP=127.0.0.1`, the default) and route Traefik to
  the container over the shared Docker network. The app joins `DOCKER_NETWORK`
  (default `homelab`, which must already exist) as `dmr-codeplug-generator` (`APP_CONTAINER_NAME`);
  PostgreSQL stays on the stack's own network;
- add it to `edge_apps` **without** `sso`, e.g.

  ```yaml
  - name: dmr-codeplug-generator
    namespace: "homelab"
    fqdn: "dmr-codeplug-generator.example.org"
    backend_url: "http://dmr-codeplug-generator:6480"
  ```

The application honours Traefik's `X-Forwarded-*` headers
(`server.forward-headers-strategy: framework`), so redirects use https and the public
host name.

## The OIDC client in Authelia

Registered in the homelab's Ansible, outside this repository. For example, with the
public host name above:

```yaml
identity_providers:
  oidc:
    clients:
      - client_id: dmr-codeplug-generator
        client_name: DMR Codeplug Generator
        client_secret: '<digest of DMR_ACCOUNT_OIDC_CLIENT_SECRET>'
        public: false
        authorization_policy: two_factor
        require_pkce: true
        pkce_challenge_method: S256
        redirect_uris:
          - https://dmr-codeplug-generator.example.org/login/oauth2/code/authelia
        scopes: [openid, profile, email, groups]
        token_endpoint_auth_method: client_secret_basic
```

Users must be in the operator group (`DMR_ACCOUNT_OPERATOR_GROUP`, default
`dmr-operators`) to log in at all; the admin group (`DMR_ACCOUNT_ADMIN_GROUP`, default
`dmr-admins`) adds administration. Anyone else who logs in through Authelia gets 403.
The application reads the `groups` claim from the ID token or the user info, so no
extra claims policy is needed.

## Environment

| Variable | Required | |
| --- | --- | --- |
| `POSTGRES_DB`, `POSTGRES_ADMIN_PASSWORD`, `POSTGRES_APP_USERNAME`, `POSTGRES_APP_PASSWORD` | yes | The database, as `scripts/bootstrap.sh` generates them |
| `POSTGRES_PORT` | | PostgreSQL's port on the host's loopback; default 5432 |
| `APP_VERSION` | yes | The release to run, e.g. `0.1.0`; there is no `latest` |
| `APP_IMAGE` | | Default `ghcr.io/brulejr/dmr-codeplug-generator` |
| `APP_BIND_IP`, `APP_PORT` | | Where the app is published on the host; default `127.0.0.1:6480` |
| `DOCKER_NETWORK` | | Traefik's shared network, joined by the app; default `homelab` |
| `APP_CONTAINER_NAME` | | The name Traefik reaches it by; default `dmr-codeplug-generator` |
| `DMR_ACCOUNT_OIDC_ISSUER_URI` | yes | Authelia's issuer, e.g. `https://auth.example.org` |
| `DMR_ACCOUNT_OIDC_CLIENT_SECRET` | yes | The client secret, in plain text (Authelia holds its digest) |
| `DMR_ACCOUNT_OIDC_CLIENT_ID` | | Default `dmr-codeplug-generator` |
| `DMR_ACCOUNT_OPERATOR_GROUP`, `DMR_ACCOUNT_ADMIN_GROUP` | | Authelia groups; defaults `dmr-operators`, `dmr-admins` |

Any other setting can be given by its full property name in upper case, e.g.
`DMR_PLUGIN_REQUIRED=target-qdmr`.
