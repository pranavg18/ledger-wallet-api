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
setup. Use `fundedWallet(amountMinor)` to create a fresh INR wallet and fund it through the API.
The helper returns the wallet UUID.

- [DatabaseHealthE2EIT](../src/test/java/com/ledgerwallet/e2e/DatabaseHealthE2EIT.java) stops
  its disposable PostgreSQL instance and checks that health changes from HTTP 200 to HTTP 503
  with status `DOWN` (NFR-OBS-1).
- [ApiDocumentationE2EIT](../src/test/java/com/ledgerwallet/e2e/ApiDocumentationE2EIT.java)
  checks that Swagger UI serves the checked-in YAML and that the generated OpenAPI description
  includes the health endpoint (NFR-DOC-1).

**Traceability:** each test's Javadoc names the requirement IDs it verifies, e.g.
`/** FR-2.3, TQ-4: replay with same key returns stored response. */`

## 2. Acceptance scenarios and current evidence

| Requirement | Key scenarios |
|---|---|
| FR-1 | [UsersAndWalletsE2eIT](../src/test/java/com/ledgerwallet/e2e/UsersAndWalletsE2eIT.java) checks wallet creation and rejects duplicate and invalid currency requests. [DepositsE2eIT](../src/test/java/com/ledgerwallet/e2e/DepositsE2eIT.java) checks the two deposit entries and balance. |
| FR-2 | [TransferEndpointIT](../src/test/java/com/ledgerwallet/api/TransferEndpointIT.java) checks byte-identical replay and balances. [DepositsE2eIT](../src/test/java/com/ledgerwallet/e2e/DepositsE2eIT.java) checks 422 for a reused key with a different body and 400 for a missing key. [RequestFingerprintTest](../src/test/java/com/ledgerwallet/api/RequestFingerprintTest.java) checks canonical key order. |
| FR-3 | [ConcurrencyIT](../src/test/java/com/ledgerwallet/concurrency/ConcurrencyIT.java) checks serial outcomes for concurrent debits, the insufficient-funds boundary, and transfers on disjoint wallets. [PostingEngineIT](../src/test/java/com/ledgerwallet/service/PostingEngineIT.java) checks that opposite-direction transfers complete without deadlock. |
| FR-4 | [LedgerImmutabilityIT](../src/test/java/com/ledgerwallet/schema/LedgerImmutabilityIT.java) checks that ledger SQL edits are rejected. [ReversalEndpointIT](../src/test/java/com/ledgerwallet/api/ReversalEndpointIT.java) checks mirrored entries, 409 for a second reversal, and 422 for reversing a reversal. |
| FR-5 | [ReconciliationEndpointIT](../src/test/java/com/ledgerwallet/api/ReconciliationEndpointIT.java) covers BALANCED, a corrupted wallet balance, and 401 without a valid token. [ReconciliationDuringTransfersIT](../src/test/java/com/ledgerwallet/api/ReconciliationDuringTransfersIT.java) verifies consistent reports during HTTP transfers. The [live skill evaluation](#simulate-transfer-against-the-real-api-2026-12-01-t316) deposits, transfers and reconciles on the real API. |
| TQ-2 | [ConcurrencyIT](../src/test/java/com/ledgerwallet/concurrency/ConcurrencyIT.java) injects a failure after the first entry insert and checks that ledger records, balances and idempotency state roll back. |
| TQ-4 | [SecurityNegativeIT](../src/test/java/com/ledgerwallet/api/SecurityNegativeIT.java) checks invalid amounts (including above 10¹² and above Long.MAX_VALUE) and malformed UUIDs. [TransferEndpointIT](../src/test/java/com/ledgerwallet/api/TransferEndpointIT.java) checks 422 for insufficient funds and same-wallet transfers. The broader concurrency suite is tracked in [#57](https://github.com/pranavg18/ledger-wallet-api/issues/57). |
| TQ-6 | [MoneyTest](../src/test/java/com/ledgerwallet/domain/MoneyTest.java) and [StrictJsonInputConfigurationTest](../src/test/java/com/ledgerwallet/config/StrictJsonInputConfigurationTest.java) check integer money and reject fractional JSON. [JdbcRepositoriesIT](../src/test/java/com/ledgerwallet/repository/JdbcRepositoriesIT.java) reads the exact posted entries back, and [DefaultLedgerPostingServiceTest](../src/test/java/com/ledgerwallet/service/DefaultLedgerPostingServiceTest.java) checks both balances after a deposit. |
| NFR-OBS-2 | [MoneyRequestLoggingFilterTest](../src/test/java/com/ledgerwallet/api/MoneyRequestLoggingFilterTest.java) covers all three routes, success, rejection, failure and omission of headers and bodies. [MoneyRequestLoggingIT](../src/test/java/com/ledgerwallet/api/MoneyRequestLoggingIT.java) checks admin rejection and redaction. [Deposit](../src/test/java/com/ledgerwallet/e2e/DepositsE2eIT.java), [transfer](../src/test/java/com/ledgerwallet/api/TransferEndpointIT.java), and [reversal](../src/test/java/com/ledgerwallet/api/ReversalEndpointIT.java) tests check the transaction ID in both original and replay logs. |

**Money-moving controller integration (T3.11).** After the service returns a committed
transaction, pass its UUID to `MoneyRequestLoggingFilter.setTransactionId(request, id)`.
Do the same when returning a replay of a successful response. Leave the ID unset when the
operation has no transaction. The filter logs the HTTP outcome around the normal request chain,
including an admin rejection, without logging the URI, header values or payloads.

### Transfer performance (NFR-PERF-1)

Once the user, wallet, deposit and transfer endpoints are available, run the app against
a disposable local PostgreSQL database on the developer laptop. The benchmark creates
40 users and wallets and leaves their ledger history in that database.

```bash
python scripts/transfer_performance.py --base-url http://localhost:8080
```

The benchmark funds 20 distinct source wallets and gives each concurrent client one
source–destination pair. It warms up with five transfers per client, then starts the timed
phase together. With the defaults, it runs 50 timed requests per client for 1,000 samples.
Each transfer has a fresh idempotency key. The timer covers the HTTP request and complete
response, excluding setup and warm-up. A non-201 response, replay or incomplete run
invalidates the measurement. The pass threshold is nearest-rank p95 strictly below 200 ms.

After running against the implemented API, record the commit, CPU, RAM, operating system,
JDK, Docker and PostgreSQL versions, effective HikariCP maximum pool size, sample count, and
measured p95. The pool size matters because clients can wait for a database connection.

| Date | Commit | Laptop and software | Timed samples | Transfer p95 | Result |
|---|---|---|---|---|---|
| 2026-11-30 | [c34ddd2](https://github.com/pranavg18/ledger-wallet-api/commit/c34ddd2d21e749d5e7dcf11df440cb1c67506d78) | Windows 11 build 26200, Intel Core i7-13650HX, 23.7 GiB RAM, JDK 21.0.9, Python 3.13.0, Docker 29.9.3, PostgreSQL 17.12, HikariCP max pool 10 | 1,000 | 34.544200 ms | PASS on #121 candidate |
| 2026-11-30 | [e5bf20d](https://github.com/pranavg18/ledger-wallet-api/commit/e5bf20d74151258b30ae3ee98dd713c0c0497dba) | Same developer laptop and local PostgreSQL 17.12, HikariCP max pool 10 | 1,000 | 69.561200 ms | PASS on main |

Both revisions used identical application code and Maven configuration. The difference in p95
shows run-to-run variation for the same application build on this laptop.

The first run used [the #121 transfer candidate](https://github.com/pranavg18/ledger-wallet-api/pull/121).
The second ran on main after #121 merged. Both used 20 clients with distinct wallet pairs,
five warm-up transfers and 50 timed transfers per client. Each run used a fresh disposable
database, and the API and database were stopped afterward.

## 3. Continuous integration plan

Workflow: `.github/workflows/ci.yml`, triggered on every push and every pull request.

| Job | Steps | Fails the PR when |
|---|---|---|
| `build-and-test` | JDK 21 + Maven cache → `./mvnw spotless:check` (lint) → `./mvnw verify` (compile, unit, integration with Testcontainers) → upload test reports | formatting is off, compilation fails, or any test fails |
| `secret-scan` | gitleaks over the full git history | a secret pattern is found |
| `validate-docs` | `scripts/validate_skills.py`, `scripts/validate_brain.py` | a SKILL.md breaks the spec or doesn't cite a note; brain frontmatter is invalid; a wikilink is broken; an ADR has no citation |

Maven `verify` runs [`ArchitectureTest`](../src/test/java/com/ledgerwallet/ArchitectureTest.java)
and checks JaCoCo line coverage from unit and integration tests. Each package in
`com.ledgerwallet.domain` and `com.ledgerwallet.service`, including their subpackages, must have
at least 80% line coverage when it contains executable code (NFR-MNT-1, NFR-MNT-3).
CI archives the coverage report from `target/site/jacoco/` with the other test reports.

Branch protection makes all three jobs required before merging to `main`.

### OpenAPI drift comparison (NFR-DOC-1)

`./mvnw verify` saves the live springdoc description to `target/generated-openapi.json`
through `ApiDocumentationE2EIT`. CI uploads it with the test reports. Compare the
checked-in contract to that generated description:

```bash
python scripts/check_openapi_drift.py docs/openapi.yaml target/generated-openapi.json
```

The comparator validates both documents as OpenAPI 3.1 before comparing them. It checks
documented problem examples against the response schema and HTTP status. It expands local
references and checks public operations, parameters, request
and response schemas, headers, media types and security. It reports missing and undocumented
public operations and identifies the changed field. The docs CI job exercises the comparator
against matching and intentionally changed fixtures. The build-and-test job compares the
complete generated contract with the reviewed YAML. Each controller method lists its problem
responses with `@ProblemResponses`, money-moving operations mark their idempotency headers with
`@IdempotentOperation`, and the DTOs carry the `@Schema` rules springdoc cannot infer.

The same CI step validates the body of a real unauthorized reconciliation response against
the generated schema for HTTP 401. Maven captures the body as `target/reconciliation-401.json`
after checking the status, media type, challenge header and error code.

After `./mvnw verify`, run the same comparison locally:

```bash
python scripts/check_openapi_drift.py docs/openapi.yaml target/generated-openapi.json \
  --problem-response GET /api/v1/admin/reconciliation 401 target/reconciliation-401.json
```

### CI results log

Record one row per stage submission and link the Actions run for its release candidate.
Label any interim run as a checkpoint.

| Date | Stage | Commit | Run | build-and-test | secret-scan | validate-docs | Notes |
|---|---|---|---|---|---|---|---|
| 2026-11-08 | 1 (local, pre-GitHub) | uncommitted | local `./mvnw verify` | PASS (7 unit, 2 IT) | n/a | PASS | First CI run pending repo creation |
| 2026-11-28 | 1 (release candidate) | `7f9be33` | [Actions run 46151405957](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46151405957) | PASS | PASS | PASS | Stage 1 review and `v0.1.0` changelog in PR #17. |
| 2026-11-29 | 2 (design checkpoint) | `d168f1a` | [Actions run 46176741519](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46176741519) | PASS | PASS | PASS | Main after architecture PR #75 merged. Includes the shared E2E base and isolated PostgreSQL smoke tests. |
| 2026-12-01 | 2 (release candidate) | `009bea2` | [Actions run 46610389679](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46610389679) | PASS | PASS | PASS | Stage 2 release PR #76 after all four laptop evaluations landed in #71. |
| 2026-11-29 | 3 (implementation checkpoint) | `e6fbc85` | [Actions run 46215678004](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46215678004) | PASS | PASS | PASS | Main after reconciliation PR #100 merged. Includes the read-only snapshot, streamed hash-chain verification, and both 100,000-entry tests. |
| 2026-11-29 | 3 (implementation checkpoint) | `46a5902` | [Actions run 46288475372](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46288475372) | PASS | PASS | PASS | Main after the live reconciliation rehearsal (#119) and stored idempotency error catalogue check (#123) merged. |
| 2026-11-30 | 3 (implementation checkpoint) | `1dbecd6` | [Actions run 46352075850](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46352075850) | PASS | PASS | PASS | Main includes architecture and coverage, request logging, the transfer benchmark harness and two live OpenAPI comparisons. |
| 2026-12-01 | 3 (implementation checkpoint) | `1d4af90` | [Actions run 46499489871](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46499489871) | PASS | PASS | PASS | Main includes the full OpenAPI gate, deposit retry, and Stage 3 brain-query evaluation. |
| 2026-12-01 | 3 (release candidate) | `87686eb` | [Actions run 46603549401](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46603549401) | PASS | PASS | PASS | Stage 3 candidate in PR #87 includes the concurrency and rollback suite, live skill evidence and D-4 test fix. |
| 2026-12-01 | 4 (release candidate) | [`889de6e`](https://github.com/pranavg18/ledger-wallet-api/commit/889de6e78094812f2fe46b6e36000a1ed6d80e03) | [Actions run 46651720197](https://github.com/pranavg18/ledger-wallet-api/actions/runs/46651720197) | PASS | PASS | PASS | SRS v1.4, accepted ADR-0013, version 1.0.0 and candidate traceability in PR #171. |

### Live reconciliation rehearsal (FR-5)

On 29 November 2026, a Windows run of [main at 9a5153e](https://github.com/pranavg18/ledger-wallet-api/commit/9a5153e084816299c4cd49ff06417221f587fa30) started the app with the Maven wrapper and a disposable local Compose database. Health returned UP before testing the reconciliation endpoint.

| Request | Observed result |
|---|---|
| GET /api/v1/admin/reconciliation without a token | 401 ADMIN_TOKEN_INVALID with WWW-Authenticate |
| Same endpoint with a valid local demo token and Accept: application/json | 200 BALANCED, zero entries and no discrepancies |
| Same endpoint with a valid local demo token and Accept: text/plain | 406 NOT_ACCEPTABLE |

The database was empty. Repeat the full Stage 4 flow with posted deposits and transfers after those endpoints land. No credential values were recorded.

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

### `simulate-transfer` against the real API (2026-12-01, T3.16)

The skill ran end to end against the implemented API, on `main` at `ace5122` (after #151 and #159
merged). The API ran from the packaged jar with the `local` profile, against a fresh Compose
PostgreSQL 17 volume: Flyway applied `V1` as `ledger_owner`, the app connected as `ledger_app`, and
the startup HMAC key check passed. `ADMIN_TOKEN` was a throwaway value generated for the run and
never printed: none of the run outputs below contains it. Evaluator: Claude Code, driven by
rudra-shroff06, on Windows 11 with Docker Desktop.

```text
python .claude/skills/simulate-transfer/scripts/simulate_transfer.py --base-url http://localhost:8080
```

| Date | Stage | Skill | Run | Result | Notes / evaluator |
|---|---|---|---|---|---|
| 2026-12-01 | 3 | simulate-transfer | Script from `main`, live API | PASS | All 12 checks passed. New wallets at 0, deposit 201, the replay returned the same 201 and body with `Idempotent-Replayed: true` and moved no money, exactly one concurrent transfer was 201 and the other 422 `INSUFFICIENT_FUNDS`, final A = 3000 and B = 7000, neither negative, reconciliation `BALANCED` (3 transactions, 6 entries, 5 wallets including the 3 system accounts; INR debits = credits = 17000). Exit code 0. |
| 2026-12-01 | 3 | simulate-transfer | Same, run again on the same ledger | PASS | All 12 checks passed. Reconciliation covered both runs: 6 transactions, 12 entries, INR debits = credits = 34000, no discrepancies. The skill is safe to repeat. |
| 2026-12-01 | 3 | simulate-transfer | `ADMIN_TOKEN` unset | Stopped (expected) | Exit code 2 before any request, so no data was created. |
| 2026-12-01 | 3 | simulate-transfer | Wrong `ADMIN_TOKEN` | FAIL (expected) | The ledger checks passed and reconciliation returned 401 `ADMIN_TOKEN_INVALID`, so the run failed with exit code 1. The old script printed the detail as `HTTP 401 401`; it now prints `HTTP 401 code=ADMIN_TOKEN_INVALID`. |
| 2026-12-01 | 3 | simulate-transfer | Fixed script, live API | PASS | All 12 checks passed again with the T3.16 fixes, exit code 0 (12 transactions, INR debits = credits = 68000, no discrepancies). |
| 2026-12-01 | 3 | simulate-transfer | Fixed script, no server running | Stopped (expected) | Exit code 2 with `FATAL: the API is not reachable at http://localhost:8080 (…connection refused…)` and no traceback. Before the fix, a refused connection ended in a `URLError` traceback with exit code 1 (Pranav's note on #66). A server lost mid-run, including during step 4, also exits 2. |

Regression tests are in `scripts/tests/test_simulate_transfer.py` (TQ-8), and CI runs them with
`python3 -m unittest discover -s scripts/tests`:

- **Failed against the old script, pass now:** an unreachable server exits 2 without a traceback
  or the token in the output; a server lost during step 4's concurrent transfers exits 2 instead of
  printing a thread traceback and exiting 1 (Pranav's review of #161); and a rejected
  reconciliation is reported by its problem `code`.
- **Already passed, kept as a guard:** an unset `ADMIN_TOKEN` stops before any request.

What this run does not cover: FR-2.4 (a reused key with a different body) is not part of the SK-5
workflow. It is tested by `DepositsE2eIT.storesRejectionsAndRefusesAReusedKey` and the
idempotency service tests, not by this skill.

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
| 2026-12-01 | Rudra Hardik Shroff (Claude Code) | Windows 11 Home, build 26300, Git Bash 5.2.37 | Full `local-check` v1 run on `main` at [be3712e](https://github.com/pranavg18/ledger-wallet-api/commit/be3712e) | PASS. Build 18 s, test suite 288 s (216 unit and 181 integration tests, 0 failures), API startup 11 s on port 8080, health returned `UP`. No API listener remained on port 8080 after exit, and Compose PostgreSQL stayed up. Docker Engine 29.9.3, Compose 5.7.0, JDK 21.0.9. No HMAC key was set in the shell, so the script used the development default, which the report omits. |

The script change landed in [#108](https://github.com/pranavg18/ledger-wallet-api/pull/108).
A Windows follow-up against merged [main at 46a5902](https://github.com/pranavg18/ledger-wallet-api/commit/46a59021c0c945f1722162ae6416446aacf4787c)
passed with Git Bash, JDK 21.0.9 and Docker 29.9.3, with no key supplied in the shell.
Build took 27 s, Maven verification took 93 s (218 tests passed), and startup took 12 s
on port 18097. The health request returned UP, the API listener closed, and the
disposable Compose database was removed. This verifies the merged script on Tanuj's laptop.

All four laptop evaluations passed. The recorded runs cover Windows with Git Bash and macOS.

### Windows `local-check` evaluation (Stage 3)

| Date | Revision | Evaluator | Result | Evidence |
|---|---|---|---|---|
| 2026-11-30 | Local integration stack `45f80ba` | Tanuj | PASS | Windows Git Bash. Build 6 s, Maven verify 128 s, startup 12 s, health UP on port 18105, and the API listener stopped. [Rehearsal and source revisions](demo.md#integrated-local-rehearsal), [merged PR #143](https://github.com/pranavg18/ledger-wallet-api/pull/143). |

The Stage 4 live `local-check` uses the release candidate ([#114](https://github.com/pranavg18/ledger-wallet-api/issues/114)).

### `brain-refine` run (2026-11-30, Stage 3)

**Evaluator.** apps05 ran the prompt in Claude Code on the real vault, in
[#127](https://github.com/pranavg18/ledger-wallet-api/pull/127), and judged the result against the
expected outcome. Unlike the Stage 2 evaluation, nothing was planted: the inbox held eight notes
from teammates' `brain-ingest` runs.

| Date | Stage | Skill | Prompt # | Result | Notes / evaluator |
|---|---|---|---|---|---|
| 2026-11-30 | 3 | brain-refine | 1 | PASS | Moved all eight inbox notes to `resources/` with `git mv` and linked each from the ledger-domain or engineering-process MOC and the index. Linked nine project notes that no MOC reached (seven Stage 2 AI sessions, two Stage 3 AI sessions and the Stage 4 knowledge-share note). Checked the two codex notes' claims against their sources (all correct) and four notes' implications against the merged code. No duplicates, so the merge step wasn't exercised. Validator passed with 0 problems before and after (50 notes after merging main); one log line. Evaluator: apps05. |

### `brain-ingest` evaluations for Stages 2 and 3

Ran both evaluations on 2026-12-01 with the skill loaded explicitly in Codex, using disposable
copies of the Stage 2 draft at `8c2254c` and Stage 3 main at `544bff9`. The new-source cases used
different topics because the RFC 9457 note already exists in both snapshots. Evaluation notes and
their index links stayed in the disposable copies. The vault validator passed after each case.

| Stage | Case | Result | Evidence |
|---|---|---|---|
| 2 | Existing topic | PASS | Extended `postgresql-concurrency-control` using the [PostgreSQL 17 locking documentation](https://www.postgresql.org/docs/17/explicit-locking.html). The note count stayed at 45. |
| 2 | New topic | PASS | [SQLite type affinity](https://www.sqlite.org/datatype3.html) produced one inbox note linked from the index and tagged with TQ-5. The validator checked 46 notes. |
| 2 | Unavailable source | PASS | The retrieval tool could not access [IEEE Xplore full text](https://ieeexplore.ieee.org/document/1137968). The failure was logged and all 46 note contents stayed identical. |
| 3 | Existing topic | PASS | Extended the same PostgreSQL concurrency note with the lock-and-recheck implications for FR-3. The note count stayed at 53. |
| 3 | New topic | PASS | [RFC 9111](https://www.rfc-editor.org/rfc/rfc9111) produced one inbox note distinguishing HTTP caching from FR-2.3 ledger replay, with an index link. The validator checked 54 notes. |
| 3 | Unavailable source | PASS | The same unavailable-source case was logged in the Stage 3 copy and all 54 note contents stayed identical. |

### `brain-query` results (2026-12-01, Stage 3)

**Evaluator.** Claude Code (Claude Opus 5.5) ran both prompts from the repo root on `main` at
`544bff9`, following `.claude/skills/brain-query/SKILL.md` step by step, in zsh on macOS.
pranavg18 drove the run and judged the results against the expected outcomes. `brain-query`
writes only a log line, so no disposable vault was needed. As in Stage 2, the skill was loaded
explicitly. The FR-5 trace rehearsed for the Stage 4 demo (T4.2) on 2026-11-30 is recorded
separately, in the
[Stage 4 knowledge-share note](../brain/projects/stage-4-knowledge-share-pranav.md#brain-query-rehearsal-t42-2026-11-30).

| Date | Stage | Skill | Prompt # | Result | Notes / evaluator |
|---|---|---|---|---|---|
| 2026-12-01 | 3 | brain-query | 1 | PASS | The answer cites [[postgresql-concurrency-control]] and ADR-0003, and every claim has a source (below). It found two gaps. Stage 2's is still open: SQLite's loose type affinity has no brain note. New: ADR-0003 and [[testcontainers-isolated-postgresql-tests]] both say the tests use `@ServiceConnection`, but `TestcontainersConfiguration` has set the URL with explicit roles since #28. Evaluator: pranavg18. |
| 2026-12-01 | 3 | brain-query | 2 | PASS | It produced the FR-2 → notes → ADRs → code → tests → skill table (below), with 6 gaps marked. Since Stage 2, code and tests exist for every FR-2 row, and Stage 2's gaps 1, 2 and 5 are closed. Evaluator: pranavg18. |

**Prompt 1 answer (abridged).** We use PostgreSQL because FR-3 needs real concurrent writes. It
locks individual rows, so transfers between unrelated wallets run in parallel, while SQLite has
one writer for the whole database file. The same note covers the patterns built on that: ordered
`FOR UPDATE` and a retry on `40001`/`40P01`. It also says the concurrency tests must run against
a real PostgreSQL, not mocks ([[postgresql-concurrency-control]]). FR-4.1's append-only rule
relies on PostgreSQL triggers and an application role that doesn't own the tables
([[flyway-migrations-append-only-triggers]]). Tests run on the same engine through Testcontainers
([[testcontainers-isolated-postgresql-tests]]). ADR-0003 records the decision, and SRS C-2 records
the deliberate deviation from the brief. *Gaps:*
1. SQLite's loose type affinity (ADR-0003) still isn't in the brain. Suggested source for
   `brain-ingest`: https://www.sqlite.org/datatype3.html.
2. ADR-0003 and [[testcontainers-isolated-postgresql-tests]] say the tests use
   `@ServiceConnection`. Since #28, `TestcontainersConfiguration` registers the URL with
   `ledger_owner` for Flyway and `ledger_app` for the app instead. A service connection would log
   in as the container's superuser and hide an FR-4.1 break, which that note itself warns about.

**Prompt 2 answer: trace of FR-2.**

| Link | Found | Gap |
|---|---|---|
| Requirement | FR-2, FR-2.1 to FR-2.10 (`docs/srs.md` 4.2) | — |
| Brain notes | [[idempotency-keys]] (FR-2, FR-2.2 to FR-2.7, FR-2.10), [[postgresql-advisory-locks]] (FR-2.5, FR-2.6), [[postgresql-savepoints]] (FR-2.6), [[testing-concurrency-in-java]] (FR-2.5), [[jakarta-bean-validation-request-input]] (FR-2.2) | 1. Four rows cite a note whose `requirements:` lacks that ID: [[idempotency-keys]] on FR-2.1, [[postgresql-concurrency-control]] on FR-2.5, [[spring-transaction-management]] and [[rfc-9457-problem-details]] on FR-2.6, and [[double-entry-bookkeeping]] on FR-2.8. 2. The FR-2.5 and FR-2.6 rows don't cite [[postgresql-advisory-locks]] or [[postgresql-savepoints]], the notes written for them |
| ADRs | ADR-0007 (FR-2.2 to FR-2.7, FR-2.10), ADR-0005 (FR-2.8), ADR-0005, ADR-0006 and ADR-0010 (FR-2.9), ADR-0010 (FR-2.2 and FR-2.6 codes) | 3. FR-2.5's row lists only ADR-0007. ADR-0006 and ADR-0009 also name FR-2.5, and ADR-0010 catalogues its 409. FR-2.4's row also leaves out ADR-0010, which catalogues `IDEMPOTENCY_KEY_REUSED` |
| Code | `api`: `TransferController`, `TransferRequest`, `IdempotencyKeyInterceptor`, `IdempotencyKeyValidator`, `RequestFingerprint`. `service`: `TransferService`, `DefaultIdempotencyService`, `DefaultRetryOnConcurrencyFailure`, `IdempotencyPurgeJob`, `DefaultLedgerPostingService`. `repository`: `JdbcIdempotencyRepository` | — (none in Stage 2) |
| Tests | Every row cites tests that exist on `main`. `TransferEndpointIT` names FR-2.1 to FR-2.9, and the idempotency unit and repository tests name their IDs | 4. FR-2.5 has no over-HTTP test on `main` yet. `ConcurrencyIT`'s in-flight duplicate test is in open #151. 5. FR-2.3's row cites `ReversalEndpointIT` for the HTTP replay, but that class names only FR-4.2 to FR-4.4, and the replay test's Javadoc names only NFR-OBS-2 |
| Skill | `simulate-transfer`: replay (FR-2.3), the first transfer created (FR-2.8), and one 201 with one 422 under concurrency (FR-2.9) | 6. FR-2.4's row lists `simulate-transfer`, but the skill never reuses a key with a different body. Its run against the real API is still T3.16 (#61) |
| Issues / PRs | #30, #37, #47, #53, #57, #58. PRs #43, #66, #102, #103, #104, #107, #121, #122, #123 | — |

Stage 2's gaps 1 and 2 were in [[idempotency-keys]]. It now says the body is stored as exact
`text`, gives the reversal path as `/transactions/{id}/reversals`, and lists FR-2.7 and FR-2.10.
Gap 5 closed when T3.2 and T3.8 merged. Gap 4 here closes when #151 merges. The others are
matrix, note and ADR wording, for the final traceability check (#111).

## 5. Defect log (TQ-8)

Every significant defect gets an issue labelled `bug` and a regression test that fails before the
fix and passes after it.

| ID | Date | Issue | Summary | Requirement | Regression test | Fixed in PR |
|---|---|---|---|---|---|---|
| D-1 | 2026-11-29 | [#105](https://github.com/pranavg18/ledger-wallet-api/issues/105) | Concurrent startup could reject the matching HMAC key: instance A read no key check, B stored the same check and posted the first entry, then A saw the entry and refused to start. A now reads the key check again before refusing. Found by Tanuj in the #99 review | FR-4.6 | [HmacKeyCheckStartupRaceIT](../src/test/java/com/ledgerwallet/service/HmacKeyCheckStartupRaceIT.java), `HmacKeyVerifierTest`: two `…PostsBetweenTheChecks` tests | [#99](https://github.com/pranavg18/ledger-wallet-api/pull/99) |
| D-2 | 2026-11-29 | [#116](https://github.com/pranavg18/ledger-wallet-api/issues/116) | The reconciliation API used repository count and total types, breaking the API-to-service layer rule when combined with #77. The service report now owns those values. | NFR-MNT-1 | [ArchitectureTest in #77](https://github.com/pranavg18/ledger-wallet-api/pull/77) failed before the fix and passed in the combined Maven run. | [#117](https://github.com/pranavg18/ledger-wallet-api/pull/117) |
| D-3 | 2026-11-30 | [#137](https://github.com/pranavg18/ledger-wallet-api/issues/137) | The transfer retry implementation directly depended on JDBC from the service layer. The fix delegates PostgreSQL error classification to a repository provider and preserves the retry budget. | NFR-MNT-1, FR-3.4 | [ArchitectureTest](../src/test/java/com/ledgerwallet/ArchitectureTest.java) failed before the fix and passed after it on the same combined stack. The existing retry tests passed. | [#138](https://github.com/pranavg18/ledger-wallet-api/pull/138), on main via [#121](https://github.com/pranavg18/ledger-wallet-api/pull/121) |
| D-4 | 2026-12-01 | [#157](https://github.com/pranavg18/ledger-wallet-api/issues/157) | The client could finish reading an HTTP response before the logging filter emitted the result. An immediate read of captured output could therefore report one missing line even when the server logged the request. | NFR-OBS-2, TQ-8 | [MoneyRequestLoggingIT](../src/test/java/com/ledgerwallet/api/MoneyRequestLoggingIT.java), [TransferEndpointIT](../src/test/java/com/ledgerwallet/api/TransferEndpointIT.java), and [ReversalEndpointIT](../src/test/java/com/ledgerwallet/api/ReversalEndpointIT.java) keep the existing redaction and exact-count checks and wait for the expected output with a deadline. | [#156](https://github.com/pranavg18/ledger-wallet-api/pull/156) |
| D-5 | 2026-11-29 | [#167](https://github.com/pranavg18/ledger-wallet-api/issues/167) | Looking up system accounts converted every row to a `Wallet`, so a test-only `Q*` currency code (`QAA`) left in the shared test database by another IT threw `IllegalArgumentException` and failed CI on #101. The lookup now reads only the requested currency's account. Found by CI on #101 | FR-1.7, TQ-5 | [JdbcRepositoriesIT](../src/test/java/com/ledgerwallet/repository/JdbcRepositoriesIT.java) `unknownCurrencySystemAccountsDontBreakTheLookup` passes on main and fails with the pre-fix lookup | [#101](https://github.com/pranavg18/ledger-wallet-api/pull/101) |
