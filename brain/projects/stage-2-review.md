---
type: review
created: 2026-11-28
author: codex
tags: [review, stage-2]
requirements: [SK-8, TQ-7]
---

# Stage 2 review

**TL;DR.** Stage 2 shipped as [`v0.2.0`](https://github.com/pranavg18/ledger-wallet-api/releases/tag/v0.2.0).
The team review, skill evaluations and passing release-candidate CI are recorded below.

## What worked

- **Tanuj’s workstream.** Review of the traceability matrix independently checked all 109 SRS
  IDs and their issue mappings. The E2E base reused the existing PostgreSQL configuration and
  verified the health endpoint through real HTTP in CI.
  [Traceability PR #70](https://github.com/pranavg18/ledger-wallet-api/pull/70) ·
  [E2E base PR #72](https://github.com/pranavg18/ledger-wallet-api/pull/72)
- **Pranav’s workstream.** Reading the merged ADRs before writing mine. ADR-0008 fitted the
  ADR-0005 schema, the ADR-0006 lock and the ADR-0007 grants without a single new column, and
  Rudra's and Aprajita's reviews found nothing to change in the design. Checking the RFCs
  themselves settled two points the brain notes left open: relative `type` URIs and
  `WWW-Authenticate` on every 401.
  [ADR-0008 PR #67](https://github.com/pranavg18/ledger-wallet-api/pull/67) ·
  [ADR-0010/0011 PR #73](https://github.com/pranavg18/ledger-wallet-api/pull/73)
- **Rudra’s workstream.** Testing a skill before the API exists. The `simulate-transfer` dry run
  against a throwaway stub of `docs/openapi.yaml` found that the deposit sent a field the schema
  rejects, so the skill could never have passed against the real API. A deliberately unsafe stub
  mode then proved the race checks really fail without locking. Checking ADR-0006 and ADR-0007
  against the PostgreSQL 17 docs settled the key-lock and savepoint order before any code exists.
  [simulate-transfer PR #66](https://github.com/pranavg18/ledger-wallet-api/pull/66) ·
  [ADR-0007 PR #43](https://github.com/pranavg18/ledger-wallet-api/pull/43)
- **Aprajita’s workstream.** Building the schema straight from the merged ADRs. V1 implements
  ADR-0005, 0007, 0008 and 0010 with every constraint named, and Rudra's line-by-line review
  found nothing to change. Running Testcontainers through the same role script as Compose means
  every IT, the older ones included, now connects as `ledger_app`, so the 35 schema ITs test the
  real FR-4.1 boundary rather than a superuser. For the interface freeze, writing the under-lock
  check order from ADR-0006 §3 and the exact SRS wording gave one order for all three operations.
  [V1 PR #94](https://github.com/pranavg18/ledger-wallet-api/pull/94) ·
  [Interfaces PR #98](https://github.com/pranavg18/ledger-wallet-api/pull/98)

## What did not work

- **Tanuj’s workstream.** The Windows preflight found Docker unavailable. The key-handling
  regression and CI passed, but those results did not cover the four required laptop runs.
  [Local-check PR #71](https://github.com/pranavg18/ledger-wallet-api/pull/71)
- **Pranav’s workstream.** My ADRs drifted from things already agreed, and each case cost a
  review round. ADR-0008 first invented its own discrepancy types instead of the contract's
  `HASH_CHAIN_BROKEN`, then dropped FR-5.6's expected and actual values. ADR-0010 put an `api`
  enum inside a `service` exception, which breaks NFR-MNT-1. Separately, four ADR PRs all edited
  the ADR index, so each needed `main` merged in and a fresh approval in a fixed order.
  [ADR-0008 PR #67](https://github.com/pranavg18/ledger-wallet-api/pull/67) ·
  [ADR-0010/0011 PR #73](https://github.com/pranavg18/ledger-wallet-api/pull/73)
- **Rudra’s workstream.** Two review rounds went on things I could have caught myself. ADR-0007
  first proposed a `UNIQUE` on `ledger_transactions.idempotency_key`, which contradicts FR-2.7:
  after the 24 h purge a key may legitimately post again. And two checks only ran after pushing:
  `validate_skills.py` needs PyYAML, which wasn't installed, and the Mermaid diagrams could only
  be checked in GitHub's rendering.
  [ADR-0007 PR #43](https://github.com/pranavg18/ledger-wallet-api/pull/43) ·
  [ADR-0006 PR #65](https://github.com/pranavg18/ledger-wallet-api/pull/65)
- **Aprajita’s workstream.** My laptop had no Docker and defaulted to Java 8, so I couldn't run
  the ITs, the Compose path or `local-check` myself; CI was my only check, and my local-check run
  is still outstanding. GitHub's Mermaid printed `\n` in class-diagram notes literally, which I
  only saw after pushing. And shared files cost approvals: #69 conflicted with #82 in the
  engineering-process MOC, and merging `main` to fix it dismissed Rudra's approval.
  [Diagrams PR #68](https://github.com/pranavg18/ledger-wallet-api/pull/68) ·
  [Brain-refine PR #69](https://github.com/pranavg18/ledger-wallet-api/pull/69)

## What we will change next stage

- **Tanuj’s workstream.** Confirm the machine and prerequisites for each skill evaluation
  before the release. For the OpenAPI gate, compare the runtime description with the reviewed
  YAML and add HTTP tests for behavior the schema cannot verify.
  [OpenAPI PR #74](https://github.com/pranavg18/ledger-wallet-api/pull/74)
- **Pranav’s workstream.** Before asking for review on a design doc, check it against
  `docs/openapi.yaml`, the exact SRS wording and the layer rules in `AGENTS.md`, and list in the
  PR which existing contracts it touches. When several PRs edit a shared index, agree the merge
  order when they open, not after the first conflict.
  [Architecture PR #75](https://github.com/pranavg18/ledger-wallet-api/pull/75)
- **Rudra’s workstream.** Before proposing a constraint or rule, check it against every SRS
  requirement that touches the same column or flow, not just the one I'm designing for. In
  Stage 3, write the hardest tests first from the ADRs (the FR-2.5 row-lock test, the FR-2.7
  fake-clock purge test and the FR-3.4 injected retries), and run both validators locally before
  every PR.
  [Sequence diagrams PR #78](https://github.com/pranavg18/ledger-wallet-api/pull/78) ·
  [Brain notes PR #80](https://github.com/pranavg18/ledger-wallet-api/pull/80)
- **Aprajita’s workstream.** Install Docker and JDK 21 before T3.1, so `./mvnw verify` and
  `local-check` run on my machine before every push. Write the T3.1 round-trip IT first (post
  through `LedgerPostingService`, then `HmacHashChainService` must find nothing), as Pranav
  suggested on #98. Check diagrams in GitHub's preview before asking for review, and merge `main`
  into PRs that touch shared notes right before requesting approval.
  [Interfaces PR #98](https://github.com/pranavg18/ledger-wallet-api/pull/98)

## Team input

Each teammate adds their own bullet under each of the three review headings.

- [x] Tanuj confirmed his three review bullets.
- [x] Aprajita adds her bullets.
- [x] Pranav adds his bullets.
- [x] Rudra adds his bullets.

## Skill evaluations

Link the final Stage 2 results from [the test plan](../../docs/testing.md#4-skill-evaluations-tq-7).

| Skill | Stage 2 evidence | Remaining work |
|---|---|---|
| `brain-ingest` | [Recorded Stage 2 results](../../docs/testing.md#brain-ingest-evaluations-for-stages-2-and-3) · [Merged #155](https://github.com/pranavg18/ledger-wallet-api/pull/155) | Three cases passed on 2026-12-01. |
| `brain-refine` | [Recorded PASS](../../docs/testing.md#brain-refine-evaluation-2026-11-28-t24) · [Merged #69](https://github.com/pranavg18/ledger-wallet-api/pull/69) | Complete. |
| `brain-query` | [Recorded Stage 2 results](../../docs/testing.md#brain-query-results-2026-11-28-t211) · [PR #79](https://github.com/pranavg18/ledger-wallet-api/pull/79) | Both prompts passed after the search fix. |
| `local-check` | [Recorded Stage 2 results](../../docs/testing.md#stage-2-local-check-evaluation-t214) · [Merged #71](https://github.com/pranavg18/ledger-wallet-api/pull/71) | All four laptop runs passed, covering macOS and Windows. |
| `simulate-transfer` | [Recorded contract dry run](../../docs/testing.md#simulate-transfer-dry-run-against-the-contract-2026-11-28-t27) | The live API evaluation follows in [T3.16](https://github.com/pranavg18/ledger-wallet-api/issues/61). |

## Draft v0.2.0 changelog

- Added the database and concurrency design, architecture diagrams, PostgreSQL V1 migration,
  runtime and migration roles, and append-only integrity tests. See
  [#75](https://github.com/pranavg18/ledger-wallet-api/pull/75),
  [#78](https://github.com/pranavg18/ledger-wallet-api/pull/78), and
  [#94](https://github.com/pranavg18/ledger-wallet-api/pull/94).
- Published the OpenAPI contract and its drift-detection design, mapped requirements to issues,
  and documented the local and CI deployments. See
  [#74](https://github.com/pranavg18/ledger-wallet-api/pull/74),
  [#70](https://github.com/pranavg18/ledger-wallet-api/pull/70), and
  [#44](https://github.com/pranavg18/ledger-wallet-api/pull/44).
- Refined the knowledge vault and recorded the brain-refine and brain-query evaluations.
  Dry-ran simulate-transfer against the approved contract. See
  [#69](https://github.com/pranavg18/ledger-wallet-api/pull/69),
  [#79](https://github.com/pranavg18/ledger-wallet-api/pull/79), and
  [#66](https://github.com/pranavg18/ledger-wallet-api/pull/66).

The [changelog](../../CHANGELOG.md#020---2026-12-01) groups the landed Stage 2 entries under
v0.2.0. The interface freeze and laptop evaluation are complete.

## Release checks

- [x] Finish the shared [interface freeze (#41)](https://github.com/pranavg18/ledger-wallet-api/issues/41).
  Tanuj's E2E fixture is merged in [#72](https://github.com/pranavg18/ledger-wallet-api/pull/72).
  Rudra's idempotency contract merged in [#104](https://github.com/pranavg18/ledger-wallet-api/pull/104),
  and his design notes merged in [#80](https://github.com/pranavg18/ledger-wallet-api/pull/80).
  Pranav's interfaces merged in [#88](https://github.com/pranavg18/ledger-wallet-api/pull/88).
  Aprajita's provider and posting interfaces merged in [#98](https://github.com/pranavg18/ledger-wallet-api/pull/98).
- [x] Record the Stage 2 skill evaluations.
- [x] Collect all four team review contributions.
- [x] Link the completed evaluation results above.
  The local-check script fix merged in [#108](https://github.com/pranavg18/ledger-wallet-api/pull/108).
  The [laptop evaluation PR #71](https://github.com/pranavg18/ledger-wallet-api/pull/71)
  merged with all four runs.
- [x] Verify the prepared v0.2.0 changelog against the landed Stage 2 work and add the release date.
- [x] Record the [passing release-candidate CI run](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46610389679)
  at `009bea2` in the [test plan](../../docs/testing.md#ci-results-log).
- [x] Obtain independent review and green CI and merge [#76](https://github.com/pranavg18/ledger-wallet-api/pull/76).
- [x] Tag the release merge commit with annotated `v0.2.0` and publish the matching GitHub release.
