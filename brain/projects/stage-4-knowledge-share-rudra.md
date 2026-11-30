---
type: project
created: 2026-12-01
author: claude-code
tags: [stage-4, knowledge-share, idempotency, transfers, reversals, concurrency]
requirements: [FR-2, FR-2.1, FR-2.2, FR-2.3, FR-2.4, FR-2.5, FR-2.6, FR-2.7, FR-2.8, FR-2.9, FR-2.10, FR-3, FR-3.1, FR-3.2, FR-3.3, FR-3.4, FR-3.5, FR-4.2, FR-4.3, FR-4.4, NFR-REL-1, NFR-REL-2, SK-5]
---

# Stage 4 knowledge share: Rudra's area (T4.4)

**TL;DR:** Rudra owns the pieces that make moving money safe to retry and safe under load:
- idempotency keys;
- the concurrency retry;
- transfers;
- reversals;
- the concurrency and rollback suite that proves them, together with the `simulate-transfer` skill.

This note is the outline for presenting them (T4.4), the script for the FR-2, FR-3 and FR-4.2 demo
segment (T4.1), and the plan for the live `simulate-transfer` run (T4.2). Anyone on the team should
be able to explain these pieces from it.

## The five pieces

| Piece | What it guarantees | Decided in | Main code | Tests that prove it |
|---|---|---|---|---|
| Idempotency keys | A repeated request gets the first response back with `Idempotent-Replayed: true` and moves no money. The same key with a different body is 422, and a duplicate still in flight is 409 at once. Only 201 and business rejections are stored, in the same transaction as the ledger writes. Records are purged after 24 h (FR-2.2 to FR-2.7, FR-2.10) | ADR-0007 | `api/IdempotencyKeyInterceptor`, `api/IdempotencyKeyValidator`, `api/RequestFingerprint`, `service/DefaultIdempotencyService`, `repository/JdbcIdempotencyRepository`, `service/IdempotencyPurgeJob`, `api/ApiStoredResponseRenderer` | `DefaultIdempotencyServiceTest`, `JdbcIdempotencyRepositoryIT`, `IdempotencyKeyValidatorTest`, `RequestFingerprintTest`, `IdempotencyKeyInterceptorIT`, `StoredErrorCodeDriftTest`, `IdempotencyPurgeJobTest` |
| Concurrency retry | Only SQLSTATE `40001` and `40P01` are retried: 4 attempts, each a fresh transaction, then 503 `CONCURRENCY_RETRY_EXHAUSTED` with nothing stored (FR-3.4) | ADR-0006 §4 | `service/DefaultRetryOnConcurrencyFailure`, `repository/PostgresConcurrencyFailureClassifier` | `DefaultRetryOnConcurrencyFailureTest`, `ConcurrencyIT.retriesPostgresSerializationAndDeadlockFailuresFromFreshTransactions`, `DepositRetryE2eIT` |
| Transfers | Exactly two entries; rejections in the FR-2.9 order (`SAME_WALLET`, then 404, `CURRENCY_MISMATCH`, `INSUFFICIENT_FUNDS`); replays byte for byte (FR-2.1, FR-2.8, FR-2.9) | ADR-0006 §3, ADR-0007 | `api/TransferController`, `service/TransferService`, `domain/PostingCommand.transfer` | `TransferEndpointIT`, `TransferServiceTest` |
| Reversals | Admin token first, then key, then body. Mirrored entries, at most one reversal per transaction, a reversal can't itself be reversed, and the funds check runs after those (FR-4.2 to FR-4.4) | ADR-0006 §3, ADR-0011 | `api/ReversalController`, `service/ReversalService`, `domain/PostingCommand.reversal` | `ReversalEndpointIT`, `ConcurrencyIT.concurrentReversalsProduceOneCreatedAndOneAlreadyReversed` |
| Concurrency and rollback proof | Real PostgreSQL races: serial outcomes, no negative balance, no deadlock, disjoint wallets independent, rollback after a mid-transfer failure, records survive a restart (FR-3.1 to FR-3.5, NFR-REL-1, NFR-REL-2) | ADR-0006 | `test/.../ConcurrencyIT`, `.claude/skills/simulate-transfer` | `ConcurrencyIT` (8 tests), `PostingEngineIT.oppositeTransfersDontDeadlock`, `ReconciliationDuringTransfersIT`, the live skill runs in `docs/testing.md` |

## How a transfer request flows

1. **`IdempotencyKeyInterceptor`** runs before the body is read. A missing, repeated or malformed
   `Idempotency-Key` is 400 (FR-2.2). On a reversal, `AdminTokenFilter` has already run, so a bad
   token is 401 before anything else (FR-4.2).
2. **`TransferController`** validates the body with Bean Validation (400 `VALIDATION_FAILED`), then
   computes the fingerprint: SHA-256 of method, path and canonical JSON, so key order and
   whitespace don't matter (FR-2.10).
3. **`RetryOnConcurrencyFailure`** wraps everything below. Each attempt is a new transaction, so a
   retried attempt never sees the failed one's writes [[sqlstate-retry-classification]].
4. **`DefaultIdempotencyService.execute`** opens a READ COMMITTED transaction (`REQUIRES_NEW`):
   - `pg_try_advisory_xact_lock` on the key. If another request holds it, that's 409
     `IDEMPOTENCY_REQUEST_IN_PROGRESS` without waiting (FR-2.5) [[postgresql-advisory-locks]].
     The repository refuses to take it outside a transaction, which review caught on #107.
   - Look up the key. Same fingerprint: return the stored status, content type and body as they
     are, marked replayed (FR-2.3). Different fingerprint: 422 `IDEMPOTENCY_KEY_REUSED` (FR-2.4).
   - Otherwise set a **savepoint** and run the transfer.
5. **`TransferService` → `DefaultLedgerPostingService`** (Aprajita's engine). `PostingCommand.transfer`
   rejects `SAME_WALLET` before any lock. The engine then locks both wallets in one
   `ORDER BY id FOR UPDATE`, checks 404, currency and funds under the lock, and writes two entries
   and both cached balances.
6. **Back in the idempotency service:**
   - **201:** the response is stored with the exact bytes the client gets, then the transaction
     commits.
   - **Business rejection** (404, 409 or 422): roll back to the savepoint, render the problem
     through `ApiStoredResponseRenderer`, store it, commit. The retry with the same key gets the
     same 422 back [[postgresql-savepoints]].
   - **Anything else** (400 from the service, 5xx): the whole transaction rolls back, nothing is
     stored, and the client may retry with the same key (FR-2.6, NFR-REL-1).
7. `MoneyMovementResponse` writes the response, adding `Idempotent-Replayed: true` only when it came
   from storage.

## Questions to be ready for

- **Why not just a unique index on the key?** A second insert of the same key *waits* for the first
  transaction. FR-2.5 needs an immediate 409, and only the non-blocking advisory lock gives that
  [[postgresql-advisory-locks]].
- **Why are rejections stored but 400s and 500s aren't?** A business rejection is a final answer:
  retrying `INSUFFICIENT_FUNDS` with the same key must give the same answer, even if money arrives
  later. A 400 never reached the business rules, and a 5xx might succeed next time, so those leave
  no record (FR-2.6). `StoredErrorCodeDriftTest` fails if a new error code isn't classified.
- **Why a savepoint?** In PostgreSQL, a failed statement aborts the whole transaction. Rolling back
  to the savepoint undoes the half-done transfer and lets the same transaction store the rejection
  [[postgresql-savepoints]].
- **Why is the retry outside the idempotency transaction?** A `40001` aborts the transaction, so
  the retry must start a brand-new one, key lock included (ADR-0006 §4).
- **Why only `40001` and `40P01`?** Spring's `PessimisticLockingFailureException` also covers `55P03`
  (lock not available), which ADR-0006 doesn't retry, so the classifier reads the SQLSTATE
  directly [[sqlstate-retry-classification]].
- **Can two transfers in opposite directions deadlock?** No. Every posting locks its wallets in one
  statement ordered by ID. `PostingEngineIT.oppositeTransfersDontDeadlock` runs 100 opposite
  transfers on 4 threads.
- **What stops two reversals of the same transaction?** The "already reversed" check runs under the
  wallet lock, and `ledger_transactions_reverses_key` is the database backstop.
  `ConcurrencyIT.concurrentReversalsProduceOneCreatedAndOneAlreadyReversed` races two of them.
- **How do you test a retry without waiting for a real race?** A test trigger makes PostgreSQL raise
  the real SQLSTATE, and a sequence counts the attempts, because a rollback doesn't undo a
  sequence [[postgresql-fault-injection-with-triggers]].
- **What's the 24-hour limit for?** Records are purged after 24 h (FR-2.7). A retry after that is
  treated as new and may move money again. That's an accepted limit (A-4), and the user guide
  tells clients not to retry that late.
- **What did review catch?**
  - #104 missed the agreed `StoredResponseRenderer`;
  - #107's `tryLock` had no transaction guard, used `JdbcTemplate` instead of `JdbcClient`, and
    added a second `Clock`;
  - #121 reached review without the transaction ID in the money-request log;
  - Pranav found that a server dying mid-run gave a thread traceback in `simulate-transfer` (#161).

## My demo segment (T4.1)

This follows my rows in [the demo script](../../docs/demo.md), right after Aprajita's segment. Her
segment leaves the source wallet at 10,000 and the destination at 0, with both IDs kept.

1. **Transfer 1,000** from source to destination, with a fresh key: 201, two entries, type
   `TRANSFER` (FR-2.8).
2. **Send the same request again with the same key:** 201 with the same body and
   `Idempotent-Replayed: true`. Balances are still 9,000 and 1,000 (FR-2.3). This needs a Bruno
   request that resends the transfer's key; the current `Transfer` request makes a new key each
   time.
3. **Two transfers of 6,000 at the same moment,** from two independent clients with fresh keys.
   One is 201, the other is 422 `INSUFFICIENT_FUNDS`, and balances are 3,000 and 7,000 (FR-3.1,
   FR-2.9). A single Bruno runner sends requests one after another, so use two clients started
   together.
4. **Reverse the 1,000 transfer** with the admin token, a fresh key and a reason: 201, type
   `REVERSAL`, mirrored entries, balances 4,000 and 6,000 (FR-4.2). The reversal request must
   target the transfer's ID, not the deposit's.
5. **Try to reverse it again,** as a new operation with a different key: 409 `ALREADY_REVERSED`
   (FR-4.3).
6. If asked about races, show `ConcurrencyIT` and its traceability rows (FR-3.1 to FR-3.5).

## Live `simulate-transfer` (T4.2)

- **Rehearsed** in T3.16 against the real API on `main` at `ace5122`: all 12 checks PASS, twice on
  the same ledger. The missing-token, wrong-token and no-server cases behaved as expected, and
  Pranav repeated it on a fresh database
  ([test plan](../../docs/testing.md#simulate-transfer-against-the-real-api-2026-12-01-t316),
  [#161](https://github.com/pranavg18/ledger-wallet-api/pull/161)).
- **Live:** run it on the release candidate **after** the Bruno segment. It creates its own fresh
  wallets, so the demo's balances don't affect it:
  `python .claude/skills/simulate-transfer/scripts/simulate_transfer.py --base-url http://localhost:8080`,
  with `ADMIN_TOKEN` set in the shell only. Then read out the table: initial and final balances,
  the PASS list, and reconciliation `BALANCED`.

## Related

- [[ledger-domain]]: the map of content for this area
- [[idempotency-keys]], [[postgresql-concurrency-control]], [[testing-concurrency-in-java]]
- [[ai-session-2026-11-29-rudra-t3-2-idempotency]], [[ai-session-2026-11-29-rudra-t3-8-t3-9]],
  [[ai-session-2026-11-30-rudra-t3-12-concurrency-rollback]],
  [[ai-session-2026-12-01-rudra-t3-16-simulate-transfer]]: how this was built
- [[stage-4-knowledge-share-pranav]]: the same outline for Pranav's area
