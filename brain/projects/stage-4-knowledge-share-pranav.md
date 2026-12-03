---
type: project
created: 2026-11-30
author: claude-code
tags: [stage-4, knowledge-share, reconciliation, hash-chain, errors, security]
requirements: [FR-4.6, FR-5, FR-5.1, FR-5.5, FR-5.6, NFR-PERF-2, NFR-SEC-3, NFR-SEC-4, NFR-SEC-5, NFR-USE-1, FR-2.6]
---

# Stage 4 knowledge share: Pranav's area (T4.4)

**TL;DR:** Pranav owns five pieces that keep money facts trustworthy:
- the error model;
- the admin token;
- the per-wallet HMAC hash chain and its startup key check;
- reconciliation;
- the check that idempotency stores the right errors.

This note is the outline for presenting them (T4.4), the script for the FR-5 demo segment (T4.1),
and the result of rehearsing the live `brain-query` run (T4.2). Anyone on the team should be able
to explain these pieces from this note.

## The five pieces

| Piece | What it guarantees | Decided in | Main code | Tests that prove it |
|---|---|---|---|---|
| Error model | Every error is an RFC 9457 problem with a catalogued `code`, and never shows SQL, class names or stack traces (NFR-USE-1, NFR-SEC-5) | ADR-0010 | `domain/ErrorCode` (14 codes), `api/ProblemType` (all 22), `api/ProblemResponseWriter`, `api/GlobalExceptionHandler`, `api/ProblemErrorController` | `ProblemTypeTest`, `ProblemResponseWriterTest`, `ProblemResponsesIT` |
| Admin token | Reversals and `/api/v1/admin/**` need `X-Admin-Token`, checked before anything else, for any method. Fails closed when `ADMIN_TOKEN` is unset (NFR-SEC-4, BR-5) | ADR-0011 | `api/AdminTokenFilter`, `config/AdminTokenConfiguration` | `AdminTokenFilterTest`, `AdminTokenFilterIT`, `AdminTokenUnsetIT`, `ReconciliationEndpointIT` |
| Hash chain and key check | Every entry carries an HMAC over its content and the previous entry's HMAC, per wallet. The app refuses to start without the key the ledger was created with (FR-4.6, NFR-SEC-3) | ADR-0008 | `domain/HmacSha256EntryHasher`, `domain/EntryHashInput`, `service/HmacHashChainService`, `service/HmacKeyVerifier`, `config/HashChainConfiguration`, `config/HmacKeyCheckConfiguration` (#128) | `HmacSha256EntryHasherTest` (golden values), `HmacHashChainServiceTest`, `HmacKeyVerifierTest`, `HmacKeyCheckIT`, `HmacKeyCheckStartupRaceIT` |
| Reconciliation | One read-only snapshot checks currencies, transactions, cached balances and every chain, and reports what's wrong (FR-5.1 to FR-5.6, NFR-PERF-2) | ADR-0005, 0006, 0008, 0009, 0010 §5, 0011 | `repository/JdbcReconciliationQueries`, `service/ReconciliationService`, `api/ReconciliationController` | `ReconciliationQueriesIT`, `ReconciliationServiceTest`/`IT`, `ReconciliationEndpointIT`, the two `ReconciliationPerformance*IT`, `ReconciliationTamperDetectionIT` (#129) |
| Idempotency drift | Only business rejections (404, 409, 422) are stored, never the two idempotency-protocol errors or a 400 or 5xx (FR-2.6) | ADR-0007 | Rudra's `IdempotencyService.isStored` | `StoredErrorCodeDriftTest` |

## How a reconciliation request flows

1. `AdminTokenFilter` runs before Spring MVC. It hashes the header and `ADMIN_TOKEN` with SHA-256
   and compares the digests with `MessageDigest.isEqual`, so the check takes the same time however
   much of the token matches. A missing, repeated or wrong token, or an unset `ADMIN_TOKEN`, gets
   401 with `WWW-Authenticate` [[admin-endpoint-protection]].
2. `ReconciliationController` calls `ReconciliationService.reconcile()`, which opens a new
   (`REQUIRES_NEW`), read-only, REPEATABLE READ transaction. Every query sees the same snapshot, so
   a transfer committing mid-run can't cause a false discrepancy (FR-5.1)
   [[ledger-reconciliation-strategies]].
3. Inside it:
   - SQL aggregates find currencies whose entries don't sum to zero, unbalanced transactions and
     stale cached balances (FR-5.2 to FR-5.4);
   - one streamed query, ordered by `(wallet_id, seq)`, feeds the chain walk (FR-5.5). That's what
     keeps 100,000 entries at about half a second [[jdbc-fetch-size-streaming]].
4. The report is `BALANCED` exactly when nothing was found. It's 200 either way, because finding a
   discrepancy is a successful run. Each discrepancy carries only its own pair: amounts for money,
   hex HMACs for a chain (ADR-0010 §5).

## Questions to be ready for

- **Why an HMAC and not a plain SHA-256 chain?** Anyone who can edit the database could recompute a
  plain hash chain after the edit. Computing a valid HMAC needs `LEDGER_HMAC_KEY`, which is never
  stored in the database [[tamper-evident-logs-hash-chains]].
- **Why one chain per wallet?** The posting engine already holds each wallet's row lock, so it can
  read the chain head (the stored HMAC at `max(seq)`) and append to it with no extra global lock.
  Each walk also stays short.
- **What can't it detect?** Deleting a wallet's newest entries. The next posting reuses the
  `seq`, so the chain looks intact. FR-5.4 still reports the wallet unless its cached balance was
  edited to match. Closing the gap needs a chain head stored outside the database, which FR-4.6
  leaves out of 1.0 (ADR-0008).
- **What if the key leaks?** Someone with database access could rebuild every chain. There's no
  key rotation in 1.0, which is an accepted risk (ADR-0008).
- **Couldn't the app's own role just turn the triggers off?** No. `ledger_app` owns no tables, so
  it can't disable triggers or `UPDATE` ledger rows. Only `ledger_owner`, which runs Flyway, or a
  superuser could, and the HMAC chain is there to catch exactly that (ADR-0008 §2)
  [[flyway-migrations-append-only-triggers]].
- **Why REPEATABLE READ, and why `REQUIRES_NEW`?** Under READ COMMITTED each query sees a newer
  snapshot. The snapshot test fails if you switch it, which was checked by mutating the code.
  `REQUIRES_NEW` gives the run its own snapshot even if a caller is already inside a transaction.
- **Why does the key check run where it does?** As a `SmartInitializingSingleton`, it runs after
  Flyway has migrated and before Tomcat opens its port, so a wrong key never serves a request
  [[spring-startup-checks-before-traffic]].
- **How did you meet NFR-PERF-2?** The first design queried each wallet's chain separately, which
  took 19.6 s for 50,001 wallets. A single streamed query brought it to 0.59 s. Both shapes, few
  long chains and many short ones, are tested on every build.
- **What did review catch?**
  - a transaction unbalanced in two currencies was reported twice (fixed with `DISTINCT ON`);
  - the startup race (#105, D-1);
  - an `api` class depending on a `repository` type (#117, D-2);
  - a test that could print the key;
  - a key-check test that used whatever `LEDGER_HMAC_KEY` the developer had exported, now pinned
    to two test keys (#128);
  - a user-guide walkthrough that edited the ledger, now replaced by the tamper test's findings,
    so the demo ledger stays intact (#129).

## My demo segment (T4.1)

The live demo is part of the viva, on v1.0.0, whose code is the same as candidate 889de6e. The
rehearsal on 889de6e and its results are on #111.

Every step only reads, so the demo ledger is left exactly as it was. This matches Pranav's row in
`docs/demo.md` (#134), and Tanuj has run the three requests in Bruno:
1. Run Bruno's **Run reconciliation**: 200 `BALANCED`, with the counts and totals of the deposits
   and transfers posted so far in the demo.
2. Run **Run without a token**: 401 `ADMIN_TOKEN_INVALID`, with `WWW-Authenticate`.
3. Run **Run without JSON**: 406 `NOT_ACCEPTABLE`.
4. Last, show the recorded result of `ReconciliationTamperDetectionIT` (#129) from the release
   candidate's CI run (Actions run 46651720197, 3/3): its report is in the run's
   `test-reports` artifact, under `failsafe-reports/`. On its own throwaway database, the trigger stopped the owner's edit, and
   one entry edited with the trigger off showed up as four findings: `CURRENCY_NOT_ZERO`,
   `UNBALANCED_TRANSACTION`, `BALANCE_MISMATCH` and `HASH_CHAIN_BROKEN`. The user guide's "What a
   discrepancy looks like" explains each one.

## `brain-query` rehearsal (T4.2), 2026-11-30

**Prompt:** "Trace FR-5 from brain note to test". This is the run to repeat live at the viva,
against the final matrix on `main`. The gap statuses below were updated on 2026-12-03, after
v1.0.0.

| Requirement | Brain notes | ADR | Code | Tests | Skill |
|---|---|---|---|---|---|
| FR-5 | [[double-entry-bookkeeping]], [[ledger-reconciliation-strategies]] | 0005, 0008, 0011 | `api/ReconciliationController` | `ReconciliationEndpointIT` | `simulate-transfer` step 5 |
| FR-5.1 | [[ledger-reconciliation-strategies]], [[admin-endpoint-protection]] | 0006, 0009, 0011 | `service/ReconciliationService` | `ReconciliationServiceTest`, `ReconciliationServiceIT`, `ReconciliationEndpointIT`, `ReconciliationDuringTransfersIT` (#132) | none |
| FR-5.2 to FR-5.4 | [[double-entry-bookkeeping]], [[ledger-reconciliation-strategies]] | 0005, 0009 | `repository/JdbcReconciliationQueries` | `ReconciliationQueriesIT`, `ReconciliationTamperDetectionIT` (#129) | `simulate-transfer` |
| FR-5.5 | [[tamper-evident-logs-hash-chains]], [[ledger-reconciliation-strategies]] | 0008 | `service/HmacHashChainService` | `HmacHashChainServiceTest`, `ReconciliationQueriesIT`, `ReconciliationTamperDetectionIT` (#129) | none |
| FR-5.6 | [[ledger-reconciliation-strategies]] | 0005, 0010 | `service/ReconciliationReport`, `api/ReconciliationResponse` | `ReconciliationResponseTest`, `ReconciliationEndpointIT` | `simulate-transfer` |

Every cited note lists these IDs in its `requirements:` and agrees with the ADRs. Every test
names its FR-5 IDs in its Javadoc.

**Gaps found:**
- **Fixed:** the matrix's ADR column was missing:
  - ADR-0005 for FR-5.2 to FR-5.6;
  - ADR-0006 and ADR-0009 for FR-5.1 to FR-5.4;
  - ADR-0011 for FR-5 and FR-5.1.

  It now names them (added to #129).
- **Fixed when #132 merged: reconciliation during live transfers.** That's FR-5.1's acceptance
  test, and [[ledger-reconciliation-strategies]] asks for it. `ReconciliationDuringTransfersIT`
  runs reconciliation while four clients make transfers, and needs every report to be
  `BALANCED`. It merged after Rudra's stack it builds on: idempotency (#107), transfers (#121)
  and reversals (#122).
- **Fixed on 2026-12-01: the skill is verified.** `simulate-transfer` passed all 12 checks against
  the real API, step 5's reconciliation included (T3.16, #161).
- **Fixed on 2026-12-03: tests missing from their rows.** Five tests named FR-5 IDs in their
  Javadoc but weren't on those rows:
  - `LedgerIntegrityIT` on FR-5;
  - `ReconciliationEndpointIT` on FR-5.4;
  - `HmacSha256EntryHasherTest` on FR-5.5;
  - `DiscrepancyTest` and `ReconciliationTamperDetectionIT` on FR-5.6.

  They're listed now. `ReconciliationServiceTest`, `ReconciliationServiceIT` and `DiscrepancyTest`
  also name FR-5 or FR-5.2 to FR-5.5 when they check how the report is built, and FR-5.1 and
  FR-5.6 already list them for that.
- **Fixed after #130 merged: NFR-PERF-2 didn't cite its brain note.** Its row now cites
  [[jdbc-fetch-size-streaming]], and so do FR-5.1 and FR-5.5, which that note also lists. The
  same check found FR-4.6 and NFR-SEC-3 missing [[spring-startup-checks-before-traffic]], and
  they now cite it too.
- **Not in the brain:** ADR-0010 §5's table of discrepancy types. No note explains it, so the ADR
  is the only source.

## Related

- [[ledger-domain]]: the map of content for this area
- [[ai-session-2026-11-30-pranav-stage-3-integrity]]: how this was built, and what review caught
- [[rfc-9457-problem-details]]: the error format
- [[hmac-sha256-in-java-jca]]: the HMAC implementation details
