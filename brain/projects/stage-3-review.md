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

- (Pranav) Writing the NFR-PERF-2 test before tuning anything. It failed on the first design: one
  hash-chain query per wallet took a median 19.6 s for 100,000 entries over 50,001 wallets, against
  a 5 s budget. Timing each phase showed the cost was 50,001 round trips, not the SQL. One streamed
  query brought it to 586 ms, and both shapes, few long chains and many short ones, now run on
  every build. [PR #100](https://github.com/pranavg18/ledger-wallet-api/pull/100),
  [results](../../docs/testing.md#reconciliation-performance-nfr-perf-2),
  [[jdbc-fetch-size-streaming]]
- (Pranav) Breaking the code on purpose to check that each important test can fail, and merging a
  branch with current `main` locally before approving it. Swapping REPEATABLE READ for READ
  COMMITTED fails the snapshot tests, and skipping the startup check fails `HmacKeyCheckIT`. The
  local merges found what a branch's own CI couldn't see: the #117 and #101 conflict in
  `ReconciliationServiceIT`, and that Aprajita's draft
  [#102](https://github.com/pranavg18/ledger-wallet-api/pull/102) passes with the startup key
  check now on `main`.

## What did not work

Capture defects or workflow problems and link any follow-up issue.

- (Pranav) Tanuj found both of the defects logged against my code:
  - **D-1** ([#105](https://github.com/pranavg18/ledger-wallet-api/issues/105)), found in review:
    my first key check refused the right key when a second instance started at the same moment.
    It was fixed in [#99](https://github.com/pranavg18/ledger-wallet-api/pull/99), with
    `HmacKeyCheckStartupRaceIT`, before #99 merged.
  - **D-2** ([#116](https://github.com/pranavg18/ledger-wallet-api/issues/116)), which reached
    `main`: my layering fix for [#115](https://github.com/pranavg18/ledger-wallet-api/pull/115)
    reached GitHub only after #115 had merged, so `main` briefly had `api` depending on
    `repository`. Tanuj fixed it in [#117](https://github.com/pranavg18/ledger-wallet-api/pull/117).
- (Pranav) Three of my PRs went further than they should have, and each cost a review round:
  - [#128](https://github.com/pranavg18/ledger-wallet-api/pull/128)'s test used whatever
    `LEDGER_HMAC_KEY` the developer had exported;
  - [#129](https://github.com/pranavg18/ledger-wallet-api/pull/129)'s user guide had a walkthrough
    that edited the ledger;
  - [#133](https://github.com/pranavg18/ledger-wallet-api/pull/133)'s ADR text claimed more about
    what gitleaks would catch than one scratch-file check showed.

## What we will change next stage

Name an action the team can verify in the Stage 4 demo or review.

- (Pranav) Push every fix before asking for approval, and run new gates such as `ArchitectureTest`
  locally first. Check this in the Stage 4 review: no defect of mine comes from a fix that arrived
  after its PR merged.
- (Pranav) Keep demos read-only and claims to what was observed. My Stage 4 demo segment changes no
  data. It runs the three Bruno reconciliation requests, then shows the recorded result of the
  isolated tamper test ([#134](https://github.com/pranavg18/ledger-wallet-api/pull/134)).

## Team input

- [ ] Aprajita adds her review bullets.
- [x] Pranav adds his review bullets.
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
  and ArchitectureTest passed with the unchanged rule from #77 in the
  [combined verification checkout for #120](https://github.com/pranavg18/ledger-wallet-api/commit/0d1800dba508abf145ba697c5bcad20729c43ee8).
  The architecture gate landed in [#77](https://github.com/pranavg18/ledger-wallet-api/pull/77).

- [#137](https://github.com/pranavg18/ledger-wallet-api/issues/137) records D-3. The
  combined stack failed the architecture gate because the transfer retry service
  directly depended on JDBC. With [#138](https://github.com/pranavg18/ledger-wallet-api/pull/138)
  applied, clean Maven verification and the architecture and retry tests passed.
  [#121](https://github.com/pranavg18/ledger-wallet-api/pull/121) brought the fix to main. #137 is closed.

Verify the status of all three defect records before release.

## Evidence to collect

| Evidence | Source | Remaining work |
|---|---|---|
| Stage 3 skill evaluations | [Skill results in the test plan](../../docs/testing.md#4-skill-evaluations-tq-7) | Record the Stage 3 results with the revision, evaluator, and outcome. |
| Windows `local-check` preflight | [Main at 46a5902](https://github.com/pranavg18/ledger-wallet-api/commit/46a59021c0c945f1722162ae6416446aacf4787c) · [Windows run record in #110](https://github.com/pranavg18/ledger-wallet-api/pull/110) | Build 27 s, verify 93 s (218 tests), startup 12 s, health UP. The listener stopped. Repeat on the release candidate. |
| Live `simulate-transfer` | [#61](https://github.com/pranavg18/ledger-wallet-api/issues/61) | Link Rudra's run against the implemented API. |
| Transfer p95 | [#60](https://github.com/pranavg18/ledger-wallet-api/issues/60) | [#141](https://github.com/pranavg18/ledger-wallet-api/pull/141) records 69.56 ms p95 on main, below the 200 ms threshold. |
| Requirement coverage | [#63](https://github.com/pranavg18/ledger-wallet-api/issues/63) and [traceability matrix](../../docs/traceability.md) | Check that the implementation and test links point to the landed work. |
| Stage 3 main checkpoint | [Passing CI on 1dbecd6](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46352075850) · [CI results log](../../docs/testing.md#ci-results-log) | Record a separate release-candidate run when ready. |
| Reconciliation performance | [Merged PR #100](https://github.com/pranavg18/ledger-wallet-api/pull/100) · [100,000-entry results](../../docs/testing.md#reconciliation-performance-nfr-perf-2) | Repeat the full posted-ledger demo after the deposit and transfer endpoints land. |
| Live reconciliation rehearsal | [Merged evidence #119](https://github.com/pranavg18/ledger-wallet-api/pull/119) | Deposits and transfers are on main in #103 and #121. Repeat the full flow after reversals land. |
| Release candidate CI | [CI results log](../../docs/testing.md#ci-results-log) | Record the candidate commit, Actions run, and check outcomes. |

## Draft v0.3.0 changelog

- Added strict JSON parsing, catalogued RFC 9457 errors, and an admin-token filter for reversal
  and reconciliation requests. See [#89](https://github.com/pranavg18/ledger-wallet-api/pull/89),
  [#91](https://github.com/pranavg18/ledger-wallet-api/pull/91), and
  [#92](https://github.com/pranavg18/ledger-wallet-api/pull/92).
- Landed the stored-response renderer through [#107](https://github.com/pranavg18/ledger-wallet-api/pull/107) and
  [#121](https://github.com/pranavg18/ledger-wallet-api/pull/121), completing [T3.3 (#48)](https://github.com/pranavg18/ledger-wallet-api/issues/48).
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

- Added the coverage and architecture gates, safe money-request logging, the 20-client
  benchmark harness, and CI drift checks for health and reconciliation.
  See [#77](https://github.com/pranavg18/ledger-wallet-api/pull/77),
  [#83](https://github.com/pranavg18/ledger-wallet-api/pull/83),
  [#84](https://github.com/pranavg18/ledger-wallet-api/pull/84), and
  [#120](https://github.com/pranavg18/ledger-wallet-api/pull/120).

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
