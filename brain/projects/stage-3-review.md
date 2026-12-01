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
- (Aprajita) Freezing the interfaces first.
  [#98](https://github.com/pranavg18/ledger-wallet-api/pull/98) fixed `LedgerPostingService`, `PostingCommand` and the wallet and ledger repositories before
  the engine existed, so Rudra's transfers and reversals and Pranav's hash chain were built against
  them in parallel. The in-memory fakes from
  [#101](https://github.com/pranavg18/ledger-wallet-api/pull/101) were reused in other services'
  unit tests.
- (Aprajita) Tests that pin the code to the contract, each checked by breaking the code first.
  `PostingEngineIT` fails if the engine chains from genesis instead of the wallet's head; the
  NFR-PERF-3 query-plan test fails if the balance is summed from `ledger_entries`;
  `LedgerIntegrityIT` checks 400 seeded postings against a model
  ([#125](https://github.com/pranavg18/ledger-wallet-api/pull/125)). The `@ProblemResponses` and
  `@IdempotentOperation` annotations from #101 and #103 were reused for transfers and reversals
  ([#142](https://github.com/pranavg18/ledger-wallet-api/pull/142),
  [#148](https://github.com/pranavg18/ledger-wallet-api/pull/148)), so CI could compare the whole
  OpenAPI contract (#118). The query-plan test is written up in
  [#144](https://github.com/pranavg18/ledger-wallet-api/pull/144).

- (Tanuj) The disposable PostgreSQL benchmark measured 69.56 ms p95 across 1,000 transfers with
  20 clients, below the 200 ms limit. Recording the tested commit, connection pool size and
  environment made the result reproducible. [#141](https://github.com/pranavg18/ledger-wallet-api/pull/141)
- (Tanuj) Checking the generated OpenAPI document against the reviewed YAML caught drift that
  passing HTTP tests alone could miss. The full comparison rejected an omitted operation
  and a transfer idempotency header marked optional.
  [#148](https://github.com/pranavg18/ledger-wallet-api/pull/148)
- (Rudra) Turning each review finding into a failing test before fixing it. On [#107](https://github.com/pranavg18/ledger-wallet-api/pull/107), Pranav
  found that `tryLock` worked outside a transaction, where `pg_try_advisory_xact_lock` returns
  `true` and releases the lock at once, so FR-2.5 would only fail under real concurrency. The new
  FR-2.5 regression test failed before the transaction guard and passed after it. The test for
  returned 404/409/422 responses also failed before its fix.
- (Rudra) Testing T3.12 against real PostgreSQL failures instead of mocks. `ConcurrencyIT` makes the
  database raise `40001`, `40P01` and `P0001` from triggers, counts attempts with a sequence that
  rollbacks don't undo, and restarts the application to prove a committed transfer survives
  (NFR-REL-2). Pranav checked that removing `FOR UPDATE` makes both serial-outcome tests fail, so
  the lock regression is caught. [#151](https://github.com/pranavg18/ledger-wallet-api/pull/151), notes in [#159](https://github.com/pranavg18/ledger-wallet-api/pull/159)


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
- (Aprajita) Stacking four PRs on an unmerged one cost more than it saved. #101, #102, #103 and
  #125 waited on #98, then on each other. `main` had to be merged into all four several times,
  mostly to resolve `docs/traceability.md` rows edited on both sides. #98, #101 and #103 each lost
  an approval to a new commit or a base change, and needed another review round.
- (Aprajita) Mistakes in my work that others or CI caught:
  - the first system-account lookup in #101 read every system account, so CI failed when another
    test's `QAA` currency shared the database; it now looks up one currency, with a regression
    test, before #101 merged;
  - #98 checked `CANNOT_REVERSE_REVERSAL` before the wallet lock, against ADR-0006 §3; Rudra
    caught it in review;
  - deposits reached `main` without the FR-3.4 retry wrapper, because its implementation was still
    on #121 ([#152](https://github.com/pranavg18/ledger-wallet-api/pull/152) adds it);
  - my Bruno `Replay deposit` request compared a header with a boolean, so it could never pass;
    Tanuj found it in a CLI run and fixed it in
    [#143](https://github.com/pranavg18/ledger-wallet-api/pull/143).

- (Tanuj) The Bruno replay request compared a text response header with a boolean. The real CLI
  run caught the mismatch and verified the corrected assertion.
  [#143](https://github.com/pranavg18/ledger-wallet-api/pull/143)
- (Tanuj) The first CI run on #146 read captured output before the server finished logging an
  admin rejection. The expected log appeared in the failed job, and the same commit passed on
  retry. [CI run](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46459463361)
- (Rudra) My first contract and implementation PRs missed points we had already agreed, and each
  cost a change-request round. [#104](https://github.com/pranavg18/ledger-wallet-api/pull/104) lacked the `StoredResponseRenderer` and the stored-or-not
  rule agreed with Pranav for T3.3. [#107](https://github.com/pranavg18/ledger-wallet-api/pull/107)'s `tryLock` had no active-transaction guard, used
  `JdbcTemplate` instead of ADR-0009's `JdbcClient`, and added a second `Clock` beside Aprajita's
  provider.
- (Rudra) Stacking and shared files slowed my reviews. [#121](https://github.com/pranavg18/ledger-wallet-api/pull/121) carried Aprajita's #98 to #103 and
  [#122](https://github.com/pranavg18/ledger-wallet-api/pull/122) stacked on it, so approvals were dismissed by base changes. #121 also reached review
  without the NFR-OBS-2 transaction ID in the money-request log and without transfers in the
  OpenAPI drift check, which Aprajita caught. Later, [#151](https://github.com/pranavg18/ledger-wallet-api/pull/151) had to wait for [#149](https://github.com/pranavg18/ledger-wallet-api/pull/149) and
  [#150](https://github.com/pranavg18/ledger-wallet-api/pull/150), because all three edited `docs/traceability.md` and the brain maps.


## What we will change next stage

Name an action the team can verify in the Stage 4 demo or review.

- (Pranav) Push every fix before asking for approval, and run new gates such as `ArchitectureTest`
  locally first. Check this in the Stage 4 review: no defect of mine comes from a fix that arrived
  after its PR merged.
- (Pranav) Keep demos read-only and claims to what was observed. My Stage 4 demo segment changes no
  data. It runs the three Bruno reconciliation requests, then shows the recorded result of the
  isolated tamper test ([#134](https://github.com/pranavg18/ledger-wallet-api/pull/134)).
- (Aprajita) No PR stacked more than one deep. Land the shared piece on `main` first, then branch
  each feature from `main`. Check this in the Stage 4 review: none of my PRs needs `main` merged in
  more than once.
- (Aprajita) Run every Bruno request I add with the Bruno CLI before asking for review, not only
  the Java tests behind it. Check this in the Stage 4 review: each `.bru` file I add or change has
  a recorded CLI run in its PR.

- (Tanuj) Run the full Bruno sequence and Windows `local-check` against the same release-candidate
  commit. Check the Stage 4 review for the commit, Bruno results, health outcome and listener
  shutdown. [#109](https://github.com/pranavg18/ledger-wallet-api/issues/109),
  [#114](https://github.com/pranavg18/ledger-wallet-api/issues/114)
- (Tanuj) Audit the traceability matrix against the release candidate before tagging. Check that
  the Stage 4 review links its CI run and records any gaps with an owner.
  [#111](https://github.com/pranavg18/ledger-wallet-api/issues/111)
- (Rudra) Before asking for review, list in the PR description each point already agreed in an ADR
  or a review thread, and where the change meets it. Check this in the Stage 4 review: no change
  request on my PRs is about something agreed earlier.
- (Rudra) Rehearse the live `simulate-transfer` run (done for T3.16 in
  [#161](https://github.com/pranavg18/ledger-wallet-api/pull/161)) on the release-candidate commit
  before the T4.2 demo, recording the commit and result. The unit test for a SQLSTATE appearing
  only on `getNextException()` landed in [#165](https://github.com/pranavg18/ledger-wallet-api/pull/165).
  Link both pieces of evidence from the Stage 4 review.
  [#61](https://github.com/pranavg18/ledger-wallet-api/issues/61)


## Team input

- [x] Aprajita adds her review bullets.
- [x] Pranav adds his review bullets.
- [x] Rudra adds his review bullets.
- [x] Tanuj adds his review bullets.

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

On 2026-12-01, both D-2 and D-3 issue links were checked as closed and their fix PRs as merged.
On this draft after syncing main at `544bff9`, `ArchitectureTest` and
`DefaultRetryOnConcurrencyFailureTest` passed all four tests. Recheck the defect log on the
release candidate.

- [#157](https://github.com/pranavg18/ledger-wallet-api/issues/157) records D-4. The
  [#149 review](https://github.com/pranavg18/ledger-wallet-api/pull/149) reproduced the race
  with a temporary delay before the filter logs. [#156](https://github.com/pranavg18/ledger-wallet-api/pull/156)
  updates the three affected HTTP tests to wait for the expected log output before asserting it.
- [#167](https://github.com/pranavg18/ledger-wallet-api/issues/167) records D-5. CI on
  [#101](https://github.com/pranavg18/ledger-wallet-api/pull/101) failed when the system-account
  lookup met a test-only `QAA` currency code in the shared test database. 2f45765 in #101 reads
  only the requested currency's account, and
  [JdbcRepositoriesIT](../../src/test/java/com/ledgerwallet/repository/JdbcRepositoriesIT.java)
  `unknownCurrencySystemAccountsDontBreakTheLookup` fails with the pre-fix lookup. Logged after
  the fix, on 2026-12-01.

## Evidence to collect

| Evidence | Source | Remaining work |
|---|---|---|
| Stage 3 skill evaluations | [Skill results in the test plan](../../docs/testing.md#4-skill-evaluations-tq-7) | `brain-refine`, [`brain-ingest`](../../docs/testing.md#brain-ingest-evaluations-for-stages-2-and-3), both [`brain-query` prompts](../../docs/testing.md#brain-query-results-2026-12-01-stage-3), Windows `local-check` and live `simulate-transfer` are recorded. |
| Windows `local-check` | [Stage 3 evaluation](../../docs/testing.md#windows-local-check-evaluation-stage-3) · [Merged rehearsal #143](https://github.com/pranavg18/ledger-wallet-api/pull/143) | Build, verify, startup, health and listener shutdown passed on `45f80ba`. The Stage 4 live run uses the release candidate. |
| Live `simulate-transfer` | [#61](https://github.com/pranavg18/ledger-wallet-api/issues/61), [#161](https://github.com/pranavg18/ledger-wallet-api/pull/161), [the recorded runs](../../docs/testing.md#simulate-transfer-against-the-real-api-2026-12-01-t316) | Done. All 12 checks PASS against the real API on `main` at `ace5122`, twice on the same ledger; the missing-token, wrong-token and no-server cases behave as expected. Pranav re-ran it on a fresh database. |
| PostgreSQL concurrency and rollback | [#57](https://github.com/pranavg18/ledger-wallet-api/issues/57), [merged #151](https://github.com/pranavg18/ledger-wallet-api/pull/151), [passing CI at `65eb933`](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46503554517) | `ConcurrencyIT` covers concurrent debits and reversals, duplicate in-flight keys, retries, disjoint wallets, rollback and restart durability. |
| Transfer p95 | [#60](https://github.com/pranavg18/ledger-wallet-api/issues/60) | [#141](https://github.com/pranavg18/ledger-wallet-api/pull/141) records 69.56 ms p95 on main, below the 200 ms threshold. |
| Requirement coverage | [#63](https://github.com/pranavg18/ledger-wallet-api/issues/63) and [traceability matrix](../../docs/traceability.md) | Check that the implementation and test links point to the landed work. |
| Stage 3 main checkpoint | [Passing CI on 1dbecd6](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46352075850) · [CI results log](../../docs/testing.md#ci-results-log) | The separate release-candidate run on `87686eb` is recorded below. |
| Reconciliation performance | [Merged PR #100](https://github.com/pranavg18/ledger-wallet-api/pull/100) · [100,000-entry results](../../docs/testing.md#reconciliation-performance-nfr-perf-2) | The posted-ledger flow passed in [#143](https://github.com/pranavg18/ledger-wallet-api/pull/143) and [#161](https://github.com/pranavg18/ledger-wallet-api/pull/161). |
| Live reconciliation rehearsal | [Merged rehearsal #143](https://github.com/pranavg18/ledger-wallet-api/pull/143) | Deposit replay, concurrent transfers, reversals and reconciliation passed on the integration stack. Repeat the full flow on the release candidate. |
| Release candidate CI | [CI results log](../../docs/testing.md#ci-results-log) · [Passing Actions run 46603549401](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46603549401) | All three checks passed on `87686eb`. |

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

- [x] Verify the landed Stage 3 implementation and regression-test links.
- [x] Collect the team's review bullets and record the Stage 3 skill evaluations.
- [x] Group the Stage 3 changelog entries under `v0.3.0`.
- [x] Record the passing candidate CI run.
- [ ] Obtain independent approval of the release PR and verify green CI on its current head.
- [ ] Merge the release PR, tag its merge commit on `main` with annotated `v0.3.0`,
  and publish the matching GitHub release.
