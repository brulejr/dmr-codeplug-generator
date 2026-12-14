# ADR-0042: Releases for a separate deployment

- Status: accepted (2026-12-14)
- Date: 2026-12-14

## Context

The application is to run on the owner's `hamsrv00`. The owner deploys it from a separate
repository, to keep code development and deployment apart. `docker/prod` assumed instead
that the host would check out this repository and build the jar itself, which needs a JDK
on the host and ties the deployment to this repository's layout.

There is no CI while the repository is private (cost), so releases are built locally. The
owner chose (2026-12-14): images in a private GHCR package, pulled by the deployment
repository with a read-only token from its vault; production starting with an empty
database; versions 0.1.0 first and semver after.

## Decision

- **Versions.** The version lives in `gradle.properties`. A release has a plain version
  (`0.1.0`); work between releases carries `-SNAPSHOT`. Minor versions for features, patch
  versions for fixes. Spring Boot's build info goes into the jar, so `/actuator/info`
  reports the version and commit of what is running.
- **Images.** `scripts/release.sh` builds a release on the owner's workstation:
    - it refuses unless the tree is clean, on `main`, level with `origin/main`, the version is
      not a snapshot and its tag does not exist;
    - it runs `./gradlew build` (tests included), then builds the image from `docker/Dockerfile`
      with OCI labels: version, commit, creation time and
      `org.opencontainers.image.source` pointing at this repository;
    - it tags `ghcr.io/brulejr/dmr-codeplug-generator:<version>`, and pushes the image and the
      git tag `v<version>` only after asking. `--dry-run` stops before pushing.
      The owner logs Docker in to `ghcr.io` with a token that may write packages; the script
      never reads or stores one. No `latest` tag: deployments name a version.
- **Private package.** The package stays private. The deployment repository logs in with a
  token that may only read packages. It can be made public when the repository is, which
  cannot be undone.
- **`docker/prod` pulls a tag** (`APP_VERSION`, required) instead of building. It stays here
  as the reference the deployment repository copies, kept in step with `docker/local` and
  `docker/dev` as before.
- **`docs/DEPLOYMENT.md`** is the contract with the deployment repository: what to pull, set,
  mount, route, back up, watch and upgrade. Host names, Ansible and secrets belong to the
  deployment repository and are not written here.
- **Empty start.** Production starts with an empty database; Flyway creates the schema on
  first start. Nothing is migrated from development.

## Consequences

- The deployment repository needs Docker and a pull token, not a JDK or this repository.
- A release is a deliberate act on the owner's workstation; nothing deploys on merge.
- Whatever runs reports its version, which makes upgrades and bug reports traceable.
- Migrations only go forward, so a rollback means restoring the backup taken before the
  upgrade; the contract says so.

## Alternatives considered

- **A public image.** Anonymous pulls and no token, but it cannot be made private again,
  and it publishes the compiled application before the repository is public.
- **Building on the host from a tag.** No registry, but the host needs a JDK, or slow Gradle
  builds inside Docker, and a checkout of this repository.
- **Image tarballs copied to the host.** No registry, but every release is a manual copy.
- **GitHub Actions builds.** The natural home for releases, ruled out while the repository
  is private.
