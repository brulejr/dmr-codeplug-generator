# ADR-0015: For qdmr, streamed contacts become a call-sign database file

- Status: accepted (2026-12-10); research done 2026-12-11 (see Amendments)
- Date: 2026-12-10

## Context
M2 planned to stream the RadioID contacts list into each target's output. The qdmr
manual (checked 2026-12-10, manual version 0.14,
[ch. 7.2](https://static.dm3mat.de/qdmr/manual/ch07s02.html)) separates two things:
- the **codeplug's contacts**, a plain list in the YAML (`- dmr: {id, name, type,
  number}`);
- the **call-sign database**, the large user list, written separately with
  `dmrconf write-db`, selected by DMR ID prefix (`--id`) and capped by `--limit`. Since
  0.11.3 `dmrconf` accepts a user-supplied JSON file (`--database=my_db.json`) in place
  of the public list.

Two facts are still unknown: the JSON file's format, which the manual does not document,
and whether qdmr supports the call-sign database on the Baofeng DM-32UV.

## Decision
- The `target-qdmr` plugin writes the streamed, filtered contacts to a call-sign
  database JSON file in the ZIP, not into the YAML. The report and a short `README`
  in the ZIP give the `dmrconf write-db --database=...` command.
- The YAML holds only the codeplug's own contacts (talkgroups, and any private contacts
  a recipe lists by name).
- M2 starts with a research step: find the JSON format in the qdmr source and confirm
  DM-32UV support. If the DM-32UV has no call-sign database in qdmr, M2's manual check
  moves to another radio and this ADR is revisited.

## Consequences
- The YAML stays small enough to open and edit in qdmr.
- Contacts reach the radio in the way qdmr intends.
- The `TargetPlugin` interface is unchanged: each target decides where streamed
  contacts go. Native CPS targets (M5) may use a CSV contacts import instead.

## Alternatives considered
- **All contacts in the YAML:** hundreds of thousands of codeplug contacts, which qdmr
  is not designed for and most radios cannot hold as codeplug contacts.
- **Leave contacts to qdmr's own download:** simplest, but loses the recipe's filters
  and makes M2 do nothing for qdmr users.

## Amendments
- 2026-12-11: the M2 research is done (ADR-0025). qdmr reads RadioID's `users.json`
  format, and qdmr 0.15.1 supports a call-sign database of up to 50,000 entries on the
  DM-32UV, so this ADR stands as written; the file is `callsign-db.json`.
