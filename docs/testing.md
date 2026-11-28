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
`TestcontainersConfiguration`, which starts a throwaway `postgres:17-alpine` container. Tests
never connect to a developer's database. Concurrency and rollback tests must **not** be annotated
`@Transactional`, because a test transaction would hide commit behaviour (see
[[spring-transaction-management]]).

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

Record one row per stage submission (link to the Actions run).

| Date | Stage | Commit | Run | build-and-test | secret-scan | validate-docs | Notes |
|---|---|---|---|---|---|---|---|
| 2026-11-08 | 1 (local, pre-GitHub) | uncommitted | local `./mvnw verify` | PASS (7 unit, 2 IT) | n/a | PASS | First CI run pending repo creation |
| 2026-11-28 | 1 (release candidate) | `7f9be33` | [Actions run 46151405957](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46151405957) | PASS | PASS | PASS | Stage 1 review and `v0.1.0` changelog in PR #17. |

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
| 2026-11-28 | Codex on Tanuj's laptop | Windows, Git Bash | Docker preflight | Expected stop, exit 2 with the Docker diagnostic. Full run pending. |
| 2026-11-28 | Codex on Tanuj's laptop | Windows, Git Bash | HMAC regression with stubbed Maven, Docker, Java, and curl | PASS. Both Maven steps and the server received the dev default for unset and empty values. A supplied value was preserved. The report omitted the key in all three cases. |
| 2026-11-28 | Pranav Goyal (reported) | macOS 15.7.9, Apple Silicon, zsh with Bash 3.2.57 | Full `local-check` v1 run for PR #71 | PASS. Build 4 s, test suite 9 s, API startup 6 s on port 8080, health returned `{"status":"UP"}`. The API stopped afterwards and Compose PostgreSQL stayed up on port 5432. Docker 29.2.1, Compose 5.0.2, JDK 21. |

Three full runs remain, including a Windows run.

## 5. Defect log (TQ-8)

Every significant defect gets an issue labelled `bug` and a regression test that fails before the
fix and passes after it.

| ID | Date | Issue | Summary | Requirement | Regression test | Fixed in PR |
|---|---|---|---|---|---|---|
| — | | | | | | |
