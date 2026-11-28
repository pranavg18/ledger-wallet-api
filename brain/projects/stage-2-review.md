---
type: review
created: 2026-11-28
author: codex
tags: [review, stage-2]
requirements: [SK-8, TQ-7]
---

# Stage 2 review

**TL;DR.** This draft collects team feedback and release evidence for
[`v0.2.0` (#42)](https://github.com/pranavg18/ledger-wallet-api/issues/42).
The Stage 2 release checks are pending.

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

## Team input

Each teammate adds their own bullet under each of the three review headings.

- [ ] Tanuj confirms or edits the draft bullets above.
- [ ] Aprajita adds her bullets.
- [x] Pranav adds his bullets.
- [ ] Rudra adds his bullets.

## Skill evaluations

Link the final Stage 2 results from [the test plan](../../docs/testing.md#4-skill-evaluations-tq-7).

| Skill | Stage 2 evidence | Remaining work |
|---|---|---|
| `brain-refine` | [PR #69](https://github.com/pranavg18/ledger-wallet-api/pull/69) | Link the merged evaluation result. |
| `brain-query` | [Recorded Stage 2 results](../../docs/testing.md#brain-query-results-2026-11-28-t211) · [PR #79](https://github.com/pranavg18/ledger-wallet-api/pull/79) | Both prompts passed after the search fix. |
| `local-check` | [Draft PR #71](https://github.com/pranavg18/ledger-wallet-api/pull/71) | Pranav's macOS run passed. Three full runs remain, including Windows. |
| `simulate-transfer` | [Recorded contract dry run](../../docs/testing.md#simulate-transfer-dry-run-against-the-contract-2026-11-28-t27) | The live API evaluation follows in [T3.16](https://github.com/pranavg18/ledger-wallet-api/issues/61). |

## Release checks

- [ ] Merge the remaining Stage 2 work and finish the shared
  [interface freeze (#41)](https://github.com/pranavg18/ledger-wallet-api/issues/41).
- [ ] Verify the Stage 2 research contributions and record the Stage 2 skill evaluations.
- [ ] Collect the four team review contributions and link the evaluation results above.
- [ ] Move the Stage 2 changelog entries from Unreleased to `v0.2.0`.
- [ ] Record the release-candidate CI run and its results in the test plan.
- [ ] Obtain independent review and green CI on the release PR, then merge it to `main`.
- [ ] Tag the release merge commit with annotated `v0.2.0` and publish the matching GitHub release.
