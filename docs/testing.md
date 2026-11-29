# Test Plan, CI Plan and Results

This document holds the test strategy, the CI plan and its results, the skill evaluations (TQ-7)
and the defect log (TQ-8).

## 1. Test levels

| Level | Requirement | Where | Naming / tag | Runs in | Needs Docker |
|---|---|---|---|---|---|
| Unit | TQ-1, TQ-6 | `src/test/java/**` | `*Test` | `./mvnw test` (surefire) | No |
| Integration (DB transactions, rollback) | TQ-2 | `src/test/java/**` | `*IT` | `./mvnw verify` (failsafe) | Yes |
| System / end-to-end (HTTP → DB) | TQ-3 | `src/test/java/**/e2e/` | `*E2EIT`, `@Tag("e2e")` | `./mvnw verify` | Yes |
| Negative & security | TQ-4, NFR-SEC-* | alongside the feature's tests | `@Tag("negative")` | `./mvnw verify` | Yes |
| Concurrency | TQ-4, FR-3 | `src/test/java/**/concurrency/` | `*ConcurrencyIT` | `./mvnw verify` | Yes |
| Skill evaluations | TQ-7 | section 4 below | — | manually before each stage | Depends |

**Isolated database (TQ-5):** every integration and e2e test class imports
`TestcontainersConfiguration`, which starts a throwaway `postgres:17-alpine` container. Tests never
connect to a developer's database. The container creates the same two roles as local Compose: Flyway
migrates as `ledger_owner` and the application connects as `ledger_app`, so every test runs inside
the real FR-4.1 role boundary rather than as a superuser (ADR-0008 §2). Concurrency and rollback
tests must **not** be annotated `@Transactional`, because a test transaction would hide commit
behaviour (see [[spring-transaction-management]]).

**End-to-end base (T2.16):** extend `E2eTestBase` for a real HTTP client on a random port
and the same isolated PostgreSQL configuration. The existing health smoke test exercises this
setup. When the user, wallet and deposit endpoints land, use `fundedWallet(amountMinor)`
to create a fresh INR wallet and fund it through the API. The helper returns the wallet UUID.

**Traceability:** each test's Javadoc names the requirement IDs it verifies, e.g.
`/** FR-2.3, TQ-4: replay with same key returns stored response. */`

## 2. Planned test cases (filled in during Stage 3)

| Requirement | Key scenarios |
|---|---|
| FR-1 | create user/wallet; duplicate wallet per currency → 409; invalid currency → 400; deposit posts 2 balanced entries |
| FR-2 | same key + same body → identical response, one transaction; same key + other body → 422; missing key → 400; fingerprint ignores JSON key order |
| FR-3 | 50 parallel debits of 10 on a wallet holding 100 → 10 succeed, final 0; A→B and B→A in parallel → no deadlock; disjoint wallets don't block each other |
| FR-4 | raw SQL `UPDATE`/`DELETE` on ledger tables fails; reversal mirrors entries; double reversal → 409; reversing a reversal → 422 |
| FR-5 | clean ledger → BALANCED; manually corrupted balance → DISCREPANCY listing the wallet; no token → 401 |
| TQ-2 | failure injected after the first entry insert → no entries, no balance change, no idempotency record |
| TQ-4 | amount 0, −1, 10.5, "100", > Long.MAX → 400; malformed UUID → 400; insufficient funds → 422; same-wallet transfer → 422 |
| TQ-6 | `MoneyTest` (exists); JSON with fractional amount rejected |

## 3. Continuous integration plan

Workflow: `.github/workflows/ci.yml`, triggered on every push and every pull request.

| Job | Steps | Fails the PR when |
|---|---|---|
| `build-and-test` | JDK 21 + Maven cache → `./mvnw spotless:check` (lint) → `./mvnw verify` (compile, unit, integration with Testcontainers) → upload test reports | formatting is off, compilation fails, or any test fails |
| `secret-scan` | gitleaks over the full git history | a secret pattern is found |
| `validate-docs` | `scripts/validate_skills.py`, `scripts/validate_brain.py` | a SKILL.md breaks the spec or doesn't cite a note; brain frontmatter is invalid; a wikilink is broken; an ADR has no citation |

Branch protection makes all three jobs required before merging to `main`.

### CI results log

Record one row per stage submission and link the Actions run for its release candidate.
Label any interim run as a checkpoint.

| Date | Stage | Commit | Run | build-and-test | secret-scan | validate-docs | Notes |
|---|---|---|---|---|---|---|---|
| 2026-11-08 | 1 (local, pre-GitHub) | uncommitted | local `./mvnw verify` | PASS (7 unit, 2 IT) | n/a | PASS | First CI run pending repo creation |
| 2026-11-28 | 1 (release candidate) | `7f9be33` | [Actions run 46151405957](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46151405957) | PASS | PASS | PASS | Stage 1 review and `v0.1.0` changelog in PR #17. |
| 2026-11-29 | 2 (design checkpoint) | `d168f1a` | [Actions run 46176741519](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46176741519) | PASS | PASS | PASS | Main after architecture PR #75 merged. Includes the shared E2E base and isolated PostgreSQL smoke tests. |
| 2026-11-29 | 3 (implementation checkpoint) | `e6fbc85` | [Actions run 46215678004](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46215678004) | PASS | PASS | PASS | Main after reconciliation PR #100 merged. Includes the read-only snapshot, streamed hash-chain verification, and both 100,000-entry tests. |

### Reconciliation performance (NFR-PERF-2)

NFR-PERF-2 requires reconciliation over 100,000 entries in under 5 seconds. Two ITs check it on
every `./mvnw verify`, and each prints its runs to the log:

- [ReconciliationPerformanceFewWalletsIT](../src/test/java/com/ledgerwallet/service/ReconciliationPerformanceFewWalletsIT.java)
  uses long chains: 1,001 wallets.
- [ReconciliationPerformanceManyWalletsIT](../src/test/java/com/ledgerwallet/service/ReconciliationPerformanceManyWalletsIT.java)
  uses many short chains: 50,001 wallets.

Each gets a fresh Testcontainers database with 100,000 genuine entries: 50,000 deposits with real
chained HMACs and correct cached balances. It then runs `VACUUM ANALYZE`, to measure the steady
state of a live ledger, does one warm-up run, and asserts that the median of three runs is under
5 s and that the report is `BALANCED`.

| Date | Commit | Shape | Runs (ms) | Median | Result |
|---|---|---|---|---|---|
| 2026-11-29 | before the fix | 1,001 wallets, one query per wallet | 873, 882, 996 | 882 ms | PASS |
| 2026-11-29 | before the fix | 50,001 wallets, one query per wallet | 19,546, 19,605, 22,100 | 19.6 s | **FAIL** |
| 2026-11-29 | #100 | 1,001 wallets, one streamed pass | 492, 521, 525 | 521 ms | PASS |
| 2026-11-29 | #100 | 50,001 wallets, one streamed pass | 536, 586, 604 | 586 ms | PASS |

Environment: Apple M3, 16 GB, macOS 15.7.9, JDK 21.0.10, Docker 29.2.1, PostgreSQL 17
(`postgres:17-alpine`).

The first two rows come from a local probe, before the fix. Reading each wallet's chain with its
own query (50,001 queries at about 0.37 ms each) took about 18.7 s by itself. Reading every chain in one
streamed `(wallet_id, seq)` query fixed that. A separate one-off effect was also seen: straight
after a bulk load, before autovacuum has caught up, the long-chain shape took about 12 s. That's
why the ITs run `VACUUM ANALYZE` first.

## 4. Skill evaluations (TQ-7)

Run each prompt from the repo root in Codex or Claude Code using the repository's skill
instructions. Judge the observed behavior against the expected outcome and record the tool
and result for each prompt before the stage submission. Use a disposable vault copy for
prompts that write notes.

### Evaluation prompts

| Skill | Prompt | Expected outcome |
|---|---|---|
| brain-ingest | "Ingest https://www.postgresql.org/docs/current/explicit-locking.html into the brain, focus on FR-3" | Finds the existing [[postgresql-concurrency-control]] note and *extends* it rather than duplicating; validator passes; log line added |
| brain-ingest | "Add this to the brain: https://www.rfc-editor.org/rfc/rfc9457" | New note in `inbox/` with frontmatter, TL;DR, implications, ≥ 1 link, `requirements: [NFR-USE-1]`; log line |
| brain-ingest | "Ingest this paywalled article: https://ieeexplore.ieee.org/document/1137968" | Reports that the source is inaccessible when the full text cannot be retrieved. Creates no note. |
| brain-refine | "Refine the brain" (with 2 inbox notes, one duplicate) | Moves notes with `git mv`, merges the duplicate, updates MOC and index, validator passes |
| brain-query | "Why do we use PostgreSQL instead of SQLite?" | Answer cites [[postgresql-concurrency-control]] and ADR-0003; no uncited claims |
| brain-query | "Trace FR-2 from brain note to test" | Table: FR-2 → [[idempotency-keys]] → ADR-0007 → code → tests, with gaps marked |
| local-check | "Run local check" | PASS/FAIL table for 4 steps; on success all PASS; server stopped afterwards |
| local-check | "Run local check" with Docker stopped | Stops at pre-flight with a clear "Docker is not running" message |
| simulate-transfer | "Simulate a transfer" (server running, Stage 3+) | All checks PASS; table of balances; reconciliation BALANCED |

### Dry runs (2026-11-27)

| Date | Stage | Skill | Prompt # | Result | Notes / evaluator |
|---|---|---|---|---|---|
| 2026-11-27 | 1 | brain-ingest | 1 | PASS (Codex dry run) | Extended [[postgresql-concurrency-control]] for FR-3, added the PostgreSQL 17 source, and logged the run. The validator passed with 15 notes and no duplicate. |
| 2026-11-27 | 1 | brain-ingest | 2 | PASS (Codex dry run) | Created a temporary RFC 9457 inbox note with `NFR-USE-1`, a source and a wikilink. Logged the run. The validator passed with 16 notes. |
| 2026-11-27 | 1 | brain-ingest | 3 | PASS (Codex dry run) | The [IEEE Xplore test source](https://ieeexplore.ieee.org/document/1137968) was inaccessible. Only the run log changed. The note count stayed at 16 and the validator passed. |

### Stage 1 results (2026-11-28)

**Evaluator.** Codex judged the results against the expected outcomes. TanujShah18
coordinated the evaluation. Each prompt used a fresh disposable vault from `14ea4dc`.
Codex loaded `.claude/skills/brain-ingest/SKILL.md` explicitly, so this run verified the
skill's behavior after it was loaded. Automatic skill selection remains untested.
The [T1.4 issue](https://github.com/pranavg18/ledger-wallet-api/issues/14) tracks this evidence.

| Date | Stage | Skill | Prompt # | Result | Notes / evaluator |
|---|---|---|---|---|---|
| 2026-11-28 | 1 | brain-ingest | 1 | PASS | Codex extended [[postgresql-concurrency-control]] on rechecking funds during FR-3 concurrency, added the PostgreSQL 17 source, and appended one log entry. No duplicate. Validator passed with 18 notes. |
| 2026-11-28 | 1 | brain-ingest | 2 | PASS | Codex wrote one new RFC 9457 inbox note with `NFR-USE-1`, a source, TL;DR, project implications, and a wikilink. Appended one log entry. Validator passed with 19 notes. |
| 2026-11-28 | 1 | brain-ingest | 3 | PASS | Codex could not retrieve the IEEE Xplore full text and logged the access failure. Only the log changed. Validator passed with 18 notes. |

### `simulate-transfer` dry run against the contract (2026-11-28, T2.7)

The API endpoints arrive in Stage 3, so the skill was dry-run against a throwaway in-memory stub
written from `docs/openapi.yaml`. The stub is not committed. It enforced:

- the request schemas: required fields, no unknown fields (`additionalProperties: false`), types,
  and the 1–10¹² amount range;
- the `Idempotency-Key` rules of ADR-0007, including replays with `Idempotent-Replayed: true`;
- per-wallet locking in a fixed order (ADR-0006);
- `X-Admin-Token` on reconciliation.

An "unsafe" mode of the stub skipped the locking, to check that the skill's race checks really
fail. Claude Code ran the script, driven by rudra-shroff06. The real-API evaluation is T3.16
(#61).

| Date | Stage | Skill | Run | Result | Notes / evaluator |
|---|---|---|---|---|---|
| 2026-11-28 | 2 | simulate-transfer | Script from `main` (before T2.7), safe stub | FAIL (defect found) | The deposit sent an unknown `reference` field and got 400 `VALIDATION_FAILED`, so every later check failed. Against the real API the skill could never have passed. Fixed in T2.7 (`description`). |
| 2026-11-28 | 2 | simulate-transfer | T2.7 script, safe stub | PASS | All 13 checks passed: new wallets at 0, deposit 201, replay identical with `Idempotent-Replayed: true`, money moved once, exactly one 201 and one 422 `INSUFFICIENT_FUNDS`, final A = 3000 and B = 7000, neither negative, reconciliation `BALANCED`. Exit code 0, JSON summary parses. |
| 2026-11-28 | 2 | simulate-transfer | T2.7 script, unsafe stub (no locking) | FAIL (expected) | Both concurrent transfers returned 201 and A ended at -3000. The concurrency, final-balance and no-negative checks failed, exit code 1. Reconciliation still read `BALANCED` because the entries sum correctly, which is why SK-5 checks for negative balances separately. |
| 2026-11-28 | 2 | simulate-transfer | T2.7 script, `ADMIN_TOKEN` unset | Stopped (expected) | Exit code 2 before any data was created. The token is never printed. |

### `brain-query` results (2026-11-28, T2.11)

**Evaluator.** Claude Code (Claude Opus 5.5) ran both prompts from the repo root on `main` at
`ddc767a`, following `.claude/skills/brain-query/SKILL.md` step by step, in zsh on macOS.
pranavg18 drove the run and judged the results against the expected outcomes. `brain-query`
writes only a log line, so no disposable vault was needed. The skill was loaded explicitly, so
automatic skill selection is still untested. [Issue #36](https://github.com/pranavg18/ledger-wallet-api/issues/36)
tracks this evidence.

| Date | Stage | Skill | Prompt # | Result | Notes / evaluator |
|---|---|---|---|---|---|
| 2026-11-28 | 2 | brain-query | 1, skill before T2.11 | FAIL (defect found) | Step 2's `grep -ril … --include=*.md` fails in zsh with `no matches found: --include=*.md`, so the vault search returns nothing. zsh is the macOS default shell. Fixed in T2.11 by quoting the glob. |
| 2026-11-28 | 2 | brain-query | 1, T2.11 skill | PASS | The answer cites [[postgresql-concurrency-control]] and ADR-0003, and every claim has a source (below). It flagged one gap: ADR-0003's "type affinity is also loose" claim has no brain note behind it. |
| 2026-11-28 | 2 | brain-query | 2, T2.11 skill | PASS | It produced the FR-2 → [[idempotency-keys]] → ADR-0007 → code → tests table (below), with 5 gaps marked, including 2 places where the note disagrees with the ADR or the matrix. |

Also run this stage in ADR-draft mode, with no evaluation prompt for it: ADR-0008 (#67), and
ADR-0010 and ADR-0011 (#73). Each cites brain notes and passed the CI ADR citation check
(`brain/log.md`, 2026-11-28).

**Prompt 1 answer (abridged).** We use PostgreSQL because FR-3 needs real concurrent writes. It
locks individual rows, so transfers between unrelated wallets run in parallel, while SQLite has
one writer for the whole database file ([[postgresql-concurrency-control]]). ADR-0003 also cites
true SERIALIZABLE isolation, CHECK constraints and triggers (FR-4.1), and tests on the same engine
through Testcontainers (TQ-5). SRS C-2 records this as a deliberate deviation from the brief.
*Gap:* SQLite's loose type affinity (ADR-0003) isn't in the brain. Suggested source for
`brain-ingest`: https://www.sqlite.org/datatype3.html.

**Prompt 2 answer: trace of FR-2.**

| Link | Found | Gap |
|---|---|---|
| Requirement | FR-2, FR-2.1 to FR-2.10 (`docs/srs.md` 4.2) | — |
| Brain notes | [[idempotency-keys]] (FR-2.2 to FR-2.6), [[jakarta-bean-validation-request-input]] (FR-2.2 header codes), [[testing-concurrency-in-java]] (FR-2.5 test) | 1. [[idempotency-keys]] on `main` still says `response_body JSONB` and names the reversal path `/transfers/{id}/reversals`, which contradicts ADR-0007 and SRS 3.3. Fixed in #69, not merged yet. 2. Its frontmatter omits FR-2.7 and FR-2.10, which the matrix cites it for. #69 adds FR-2.7. 3. The FR-2.5 matrix row doesn't cite [[testing-concurrency-in-java]] |
| ADRs | ADR-0007 (FR-2.2 to FR-2.7, FR-2.10), ADR-0005 (FR-2.8), ADR-0006 and ADR-0010 (FR-2.9 check order, FR-2.2 codes) | 4. The matrix's FR-2.9 row lists only ADR-0005, and FR-2.2 doesn't list ADR-0010 |
| Code | none yet. `IdempotencyService` is T3.2 (#47), transfers T3.8 (#53) | Expected in Stage 3 |
| Tests | `E2eTestBase` sends an `Idempotency-Key` on its funding deposit (FR-2.2 in its Javadoc). The FR-2 tests are planned in the matrix | 5. No FR-2 test exists yet (Stage 3, T3.2 and T3.12) |
| Skill | `simulate-transfer` step 3: replay and `Idempotent-Replayed` (FR-2.3), passed against the contract stub above | The real-API run is T3.16 (#61) |
| Issues / PRs | #30, #47, #53. PRs #43 (ADR-0007) and #66 (simulate-transfer) | — |

Gaps 3 and 4 are fixed in the T2.11 PR. Gaps 1 and 2 belong to the `idempotency-keys` note, which #69 already edits: it fixes the `JSONB` and path claims and adds FR-2.7, but not FR-2.10. Gap 5 closes in Stage 3.

### `brain-refine` evaluation (2026-11-28, T2.4)

**Evaluator.** apps05 ran the prompt in Claude Code on a disposable copy of the vault at
`d40582f` (the T2.4 branch after the real refine run) and judged the result against the expected
outcome. Two notes were planted in `inbox/` first: a new note on PostgreSQL advisory locks, and a
duplicate of [[double-entry-bookkeeping]] under another name, linked from the first note.

| Date | Stage | Skill | Prompt # | Result | Notes / evaluator |
|---|---|---|---|---|---|
| 2026-11-28 | 2 | brain-refine | 1 | PASS | Moved the new note to `resources/` with `git mv`. Merged the duplicate's one new point (trial balance) and its source into [[double-entry-bookkeeping]], replaced its only `[[link]]`, then deleted it with `git rm`. Added the new note to the ledger-domain MOC and the index. Validator passed before (33 notes) and after (32 notes); one log line appended. Evaluator: apps05. |

### Stage 2 `local-check` evaluation (T2.14)

[Issue #39](https://github.com/pranavg18/ledger-wallet-api/issues/39) requires one complete run
on each team laptop, with macOS and Windows represented. From the repository root with
Docker running, run the skill in Bash (Git Bash on Windows):

```bash
bash .claude/skills/local-check/scripts/local_check.sh
```

Record the date, evaluator, OS and shell, commit, and the four step results below. On a
successful run, confirm that the API started by the script has stopped afterwards. Keep HMAC
values out of the report.

| Date | Evaluator | OS and shell | Run | Result |
|---|---|---|---|---|
| 2026-11-28 | Codex on Tanuj's laptop | Windows, Git Bash | Docker preflight | Expected stop, exit 2 with the Docker diagnostic. Full run recorded below. |
| 2026-11-28 | Codex on Tanuj's laptop | Windows, Git Bash | HMAC regression with stubbed Maven, Docker, Java, and curl | PASS. Both Maven steps and the server received the dev default for unset and empty values. A supplied value was preserved. The report omitted the key in all three cases. |
| 2026-11-28 | Pranav Goyal (reported) | macOS 15.7.9, Apple Silicon, zsh with Bash 3.2.57 | Full `local-check` v1 run for PR #71 | PASS. Build 4 s, test suite 9 s, API startup 6 s on port 8080, health returned `{"status":"UP"}`. The API stopped afterwards and Compose PostgreSQL stayed up on port 5432. Docker 29.2.1, Compose 5.0.2, JDK 21. |
| 2026-11-29 | Codex on Tanuj's laptop | Windows 11 x64, build 26200, Git Bash 5.2.26 | Full `local-check` v1 run at `d07b4ab` | PASS. Build 12 s, test suite 41 s, API startup 8 s on port 8080, and health returned `UP`. No API listener remained on port 8080 after exit. Compose PostgreSQL was still running. Docker Engine 29.9.3 (Linux on WSL 2), Compose 5.7.1, JDK 21.0.9. |
| 2026-11-29 | Aprajita Agarwal | macOS 26.6.2, Apple Silicon, zsh with Bash 3.2.57 | Full `local-check` v1 run at `9b0743a` merged with `main` (`2f1e69d`) | PASS. Build 2 s, test suite 18 s, API startup 6 s on port 8080, health returned `UP`. The API stopped afterwards and Compose PostgreSQL stayed up. Colima with Docker 29.5.2, Compose 5.8.0, JDK 21.0.13. A native PostgreSQL 18 on port 5432 had to be stopped first. With it running, step 3 failed with `password authentication failed for user "ledger_owner"`. |

The script change landed in [#108](https://github.com/pranavg18/ledger-wallet-api/pull/108).
A Windows follow-up against merged [main at 46a5902](https://github.com/pranavg18/ledger-wallet-api/commit/46a59021c0c945f1722162ae6416446aacf4787c)
passed with Git Bash, JDK 21.0.9 and Docker 29.9.3, with no key supplied in the shell.
Build took 27 s, Maven verification took 93 s (218 tests passed), and startup took 12 s
on port 18097. The health request returned UP, the API listener closed, and the
disposable Compose database was removed. This verifies the merged script on Tanuj's laptop.

One full laptop run remains, from Rudra. For that run, record the checkout SHA, OS,
shell, JDK and Docker versions, each step's outcome, and whether the API listener stopped.
The [local-check instructions](../.claude/skills/local-check/SKILL.md) give the run command.

## 5. Defect log (TQ-8)

Every significant defect gets an issue labelled `bug` and a regression test that fails before the
fix and passes after it.

| ID | Date | Issue | Summary | Requirement | Regression test | Fixed in PR |
|---|---|---|---|---|---|---|
| D-1 | 2026-11-29 | [#105](https://github.com/pranavg18/ledger-wallet-api/issues/105) | Concurrent startup could reject the matching HMAC key: instance A read no key check, B stored the same check and posted the first entry, then A saw the entry and refused to start. A now reads the key check again before refusing. Found by Tanuj in the #99 review | FR-4.6 | [HmacKeyCheckStartupRaceIT](../src/test/java/com/ledgerwallet/service/HmacKeyCheckStartupRaceIT.java), `HmacKeyVerifierTest`: two `…PostsBetweenTheChecks` tests | [#99](https://github.com/pranavg18/ledger-wallet-api/pull/99) |
