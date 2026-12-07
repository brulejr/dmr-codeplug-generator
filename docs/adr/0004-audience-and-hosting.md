# ADR-0004: Personal use by the owner and a few friends, on the homelab

- Status: accepted
- Date: 2026-12-07

## Context
Audience size drives authentication (ADR-0005), multi-tenancy effort, and which
RepeaterBook API terms apply (commercial or public-facing use needs paid access or
extra conditions).

## Decision
The app serves the owner and a few invited friends. It runs on the owner's homelab
behind Traefik, non-commercially. There is no public sign-up; accounts exist only for
people in the Authelia operator group.

## Consequences
- RepeaterBook access is requested as personal, non-commercial use; attribution is
  still shown.
- Multi-user features (owner scoping, sharing) are still required, since friends use
  it, but admin tooling can stay small.
- One application instance; no horizontal scaling work.

## Alternatives considered
- **Club:** more users and an admin-managed membership; not needed now.
- **Public internet:** sign-up, abuse handling and stricter source terms; out of scope.
