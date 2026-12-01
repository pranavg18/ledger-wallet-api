---
type: research
created: 2026-11-28
author: rudra-shroff06
tags: [postgresql, transactions, spring, idempotency]
requirements: [FR-2.6, FR-4.3, NFR-DB-2, NFR-REL-1]
sources: [https://www.postgresql.org/docs/17/tutorial-transactions.html, https://www.postgresql.org/docs/17/sql-savepoint.html, https://www.postgresql.org/docs/17/sql-rollback-to.html, https://www.postgresql.org/docs/17/sql-release-savepoint.html, https://www.postgresql.org/docs/17/explicit-locking.html, https://www.postgresql.org/docs/17/errcodes-appendix.html, https://docs.spring.io/spring-framework/docs/7.0.10/javadoc-api/org/springframework/transaction/SavepointManager.html]
---

# PostgreSQL savepoints (and recovering from an error mid-transaction)

**TL;DR:** A savepoint marks a point inside a transaction. `ROLLBACK TO SAVEPOINT` undoes only
what came after it, and the transaction carries on. In PostgreSQL this is also the **only** way to
keep using a transaction after a statement fails: without it, every later statement is refused
until the whole transaction ends.

## My takeaway

ADR-0007 has to store a *rejection* (say 409 `ALREADY_REVERSED` from a unique violation) in the
same transaction that hit the error. I first assumed you could just catch the exception and run
the `INSERT`. In PostgreSQL you can't, because the failed statement puts the transaction in an
aborted state (`25P02 in_failed_sql_transaction`). Rolling back to a savepoint taken before the
action is what makes "store the rejection" possible.

## Key ideas

- **`SAVEPOINT name`** marks the current state. Savepoints exist only inside a transaction block.
- **`ROLLBACK TO SAVEPOINT name`** discards every change made after the mark and keeps everything
  before it. The savepoint stays defined, so you can roll back to it again. Savepoints created
  after it are destroyed.
- **`RELEASE SAVEPOINT name`** drops the mark but keeps the changes, merging them into the
  enclosing transaction. You can't release a savepoint while the transaction is aborted; you have
  to roll back to it instead.
- **Errors abort the transaction.** After a failed statement, PostgreSQL rejects further commands
  (SQLSTATE `25P02`) until `ROLLBACK` or `ROLLBACK TO SAVEPOINT`.
- **Locks follow the savepoint.** A lock acquired after the savepoint is released when you roll
  back to it. Locks acquired before it are kept.
- **Nothing is visible early.** Other sessions see none of this until the outer transaction
  commits, and rolled-back work is never seen at all.
- **Spring.** `TransactionStatus` is a `SavepointManager`: `createSavepoint()`,
  `rollbackToSavepoint(sp)`, `releaseSavepoint(sp)`, mapped onto JDBC `Connection.setSavepoint`.
  The Javadoc says to use this programmatic form only for advanced needs, and that
  `PROPAGATION_NESTED` is otherwise preferable.

## Implications for our project

- **ADR-0007 §3, step 4:** `IdempotencyService` takes the key lock, looks up the key, then sets a
  savepoint and runs the action. If the action throws a `DomainException`, the service rolls back
  to the savepoint and stores a response only when `isStored(errorCode)` is true; the renderer
  produces the exact bytes persisted for replay (FR-2.6). Returned non-201 responses are not
  stored, and in-progress or reused-key protocol errors are thrown outside this stored-error path.
- **Partial writes disappear.** If a reversal inserted its transaction row and then failed a check,
  rolling back to the savepoint removes the row, so nothing half-done is committed (NFR-REL-1).
- **Constraint backstops stay recoverable.** A second concurrent reversal that hits
  `UNIQUE (reverses_transaction_id)` (`23505`) can be mapped to `ALREADY_REVERSED` (FR-4.3,
  NFR-DB-2). The service continues its outer transaction only after rolling back to the
  savepoint; it stores the response only if the mapped code is selected by `isStored`.
- **Wallet locks go, the key lock stays.** Wallet locks are taken after the savepoint, so the
  rollback releases them early. The key lock was taken before it, so the duplicate-request guard
  holds until commit ([[postgresql-advisory-locks]]).
- **5xx is different.** A failure that isn't a stored business rule rolls back the whole
  transaction, including the idempotency record, so the client can retry (FR-2.6). That includes
  `40001`/`40P01`, which the retry wrapper outside the transaction handles.
- **T3.2 choice.** Inside the `TransactionTemplate` callback, either call
  `status.createSavepoint()` / `rollbackToSavepoint()` directly, or run the action in a nested
  `TransactionTemplate` with `PROPAGATION_NESTED`. The tests must prove the stored rejection and
  the absence of ledger rows either way.

## Related

- [[spring-transaction-management]]: transaction boundaries and `TransactionTemplate`
- [[idempotency-keys]]: which responses are stored (FR-2.6)
- [[postgresql-advisory-locks]]: the key lock taken before the savepoint
- [[reversals-refunds-adjustments]]: the reversal rules behind the FR-4.3 backstop
- [[ledger-domain]]
