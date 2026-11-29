---
type: review
created: 2026-11-29
author: codex
tags: [review, stage-3]
requirements: [SK-8, TQ-7, TQ-8]
---

# Stage 3 review

**TL;DR.** This draft tracks evidence and team feedback for the
[`v0.3.0` release (#64)](https://github.com/pranavg18/ledger-wallet-api/issues/64).
Add results as implementation PRs merge and the team runs against the real API.

## What worked

Add one observation per teammate with a PR, test, or evaluation that supports it.

## What did not work

Capture defects or workflow problems and link any follow-up issue.

## What we will change next stage

Name an action the team can verify in the Stage 4 demo or review.

## Team input

- [ ] Aprajita adds her review bullets.
- [ ] Pranav adds his review bullets.
- [ ] Rudra adds his review bullets.
- [ ] Tanuj adds his review bullets.

## Defects and regression evidence

Use the [GitHub defect form](https://github.com/pranavg18/ledger-wallet-api/issues/new?template=bug.yml)
for significant defects and cite the requirement and reproduction details. Add the issue,
regression test and fix PR to the [test plan's defect log](../../docs/testing.md#5-defect-log-tq-8).
Before release, check the tested fix for each Stage 3 entry.

- [#105](https://github.com/pranavg18/ledger-wallet-api/issues/105) tracks the FR-4.6 startup race.
  [The #99 review](https://github.com/pranavg18/ledger-wallet-api/pull/99#pullrequestreview-6101059218)
  records the reproduction. The fix merged in [#99](https://github.com/pranavg18/ledger-wallet-api/pull/99)
  with [HmacKeyCheckStartupRaceIT](../../src/test/java/com/ledgerwallet/service/HmacKeyCheckStartupRaceIT.java).
  Defect D-1 is recorded in the test plan.
- [#116](https://github.com/pranavg18/ledger-wallet-api/issues/116) is recorded as defect D-2.
  [#117](https://github.com/pranavg18/ledger-wallet-api/pull/117) fixed the API dependency,
  and ArchitectureTest passed with the unchanged rule from #77.

## Evidence to collect

| Evidence | Source | Remaining work |
|---|---|---|
| Stage 3 skill evaluations | [Skill results in the test plan](../../docs/testing.md#4-skill-evaluations-tq-7) | Record the Stage 3 results with the revision, evaluator, and outcome. |
| Live `simulate-transfer` | [#61](https://github.com/pranavg18/ledger-wallet-api/issues/61) | Link Rudra's run against the implemented API. |
| Transfer p95 | [#60](https://github.com/pranavg18/ledger-wallet-api/issues/60) | Link the measured p95 from a developer laptop with local PostgreSQL. |
| Requirement coverage | [#63](https://github.com/pranavg18/ledger-wallet-api/issues/63) and [traceability matrix](../../docs/traceability.md) | Check that the implementation and test links point to the landed work. |
| Stage 3 main checkpoint | [Passing CI on e6fbc85](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46215678004) · [Merged evidence #106](https://github.com/pranavg18/ledger-wallet-api/pull/106) | Record a separate release-candidate run when ready. |
| Reconciliation performance | [Merged PR #100](https://github.com/pranavg18/ledger-wallet-api/pull/100) · [100,000-entry results](../../docs/testing.md#reconciliation-performance-nfr-perf-2) | Run the API-level checks when the authenticated controller lands. |
| Live reconciliation rehearsal | [Merged evidence #119](https://github.com/pranavg18/ledger-wallet-api/pull/119) | Repeat the full flow with posted deposits and transfers on the release candidate. |
| Release candidate CI | [CI results log](../../docs/testing.md#ci-results-log) | Record the candidate commit, Actions run, and check outcomes. |

## Draft v0.3.0 changelog

- Added strict JSON parsing, catalogued RFC 9457 errors, and an admin-token filter for reversal
  and reconciliation requests. See [#89](https://github.com/pranavg18/ledger-wallet-api/pull/89),
  [#91](https://github.com/pranavg18/ledger-wallet-api/pull/91), and
  [#92](https://github.com/pranavg18/ledger-wallet-api/pull/92).
- Added HMAC key configuration, ledger key-verification logic, and reconciliation over a
  read-only snapshot. Added the authenticated reconciliation endpoint and verified the
  100,000-entry performance budget. See
  [#95](https://github.com/pranavg18/ledger-wallet-api/pull/95),
  [#99](https://github.com/pranavg18/ledger-wallet-api/pull/99),
  [#100](https://github.com/pranavg18/ledger-wallet-api/pull/100), and
  [#115](https://github.com/pranavg18/ledger-wallet-api/pull/115).
- Added the user-guide and Bruno collection foundations, Compose role troubleshooting, and the
  Stage 3 CI and reconciliation evidence. See
  [#81](https://github.com/pranavg18/ledger-wallet-api/pull/81),
  [#96](https://github.com/pranavg18/ledger-wallet-api/pull/96), and
  [#106](https://github.com/pranavg18/ledger-wallet-api/pull/106).

Add the remaining API, CI, and live verification evidence before moving these entries into the
release changelog. The required live OpenAPI comparison is tracked in
[#118](https://github.com/pranavg18/ledger-wallet-api/issues/118).

## Release checks

- [ ] Merge the Stage 3 work and review the defect and regression-test links.
- [ ] Collect the team's review bullets and record the Stage 3 skill evaluations.
- [ ] Move the Stage 3 changelog entries from Unreleased to `v0.3.0`.
- [ ] Record the candidate CI run and obtain independent approval of the release PR.
- [ ] Merge the release PR, tag its merge commit on `main` with annotated `v0.3.0`,
  and publish the matching GitHub release.
