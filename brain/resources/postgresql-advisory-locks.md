---
type: research
created: 2026-11-28
author: rudra-shroff06
tags: [postgresql, concurrency, locking, idempotency]
requirements: [FR-2.5, FR-2.6, FR-3.3, FR-3.4, NFR-REL-1]
sources: [https://www.postgresql.org/docs/17/explicit-locking.html, https://www.postgresql.org/docs/17/functions-admin.html]
---

# PostgreSQL advisory locks

**TL;DR:** An advisory lock is a lock on a number that only means what the application says it
means. `pg_try_advisory_xact_lock(bigint)` takes it without waiting and returns `true` or
`false`, and the lock is released by itself when the transaction ends. That makes it a good fit
for "is this idempotency key already in flight?" (FR-2.5).

## My takeaway

I used this in ADR-0007. A unique index on the key looks like enough to stop duplicates, but a
second insert of the same key *waits* for the first transaction, and FR-2.5 says it must get 409
without waiting. The try-lock variant answers immediately. The other thing I hadn't realised is
that the session-level variants ignore rollback, which would be dangerous behind a connection
pool. So we only use the `_xact_` form.

## Key ideas

- **Application-defined.** The database doesn't tie the lock to any row or table. It only
  promises that two holders of the same ID conflict. Using it correctly is the application's job.
- **Two scopes:**
  - *Session level* (`pg_advisory_lock`, `pg_try_advisory_lock`): held until unlocked or the
    session ends. It does **not** follow transaction semantics: a lock taken in a transaction that
    rolls back is still held. Requests stack, so N locks need N unlocks.
  - *Transaction level* (`pg_advisory_xact_lock`, `pg_try_advisory_xact_lock`): released
    automatically at commit or rollback. There is no way to unlock it early.
- **Wait or not.** `pg_advisory_xact_lock` waits. `pg_try_advisory_xact_lock` returns `false` at
  once if another session holds the lock.
- **Keys.** One `bigint` or two `integer`s. The docs say the two key spaces don't overlap. Keys
  are shared by everything in the database, so different features need IDs that can't collide.
- **Re-entrant per session.** If a session already holds a lock, asking again always succeeds.
- **Visible and limited.** Held locks appear in `pg_locks` (`locktype = 'advisory'`). They share
  the lock table sized by `max_locks_per_transaction` and `max_connections`, so code must not take
  unbounded numbers of them.
- **Savepoints.** The docs' general rule is that a lock taken *after* a savepoint is released if
  you roll back to that savepoint. Transaction-level advisory locks behave like regular locks.

## Implications for our project

- **FR-2.5 (ADR-0007 §3, step 2):** `IdempotencyService` calls
  `pg_try_advisory_xact_lock(lockId)`, where `lockId` is the first 8 bytes of SHA-256 of the key,
  read as a signed `bigint`. If the try-lock returns `false`, the service throws
  `IDEMPOTENCY_REQUEST_IN_PROGRESS`; it is never rendered or stored as a replayable response.
- **Collisions are harmless.** Two different keys hashing to the same `lockId` only cause a
  spurious 409, which the client retries. Correctness rests on the `idempotency_keys` primary key,
  not on the lock ID.
- **Take it before the savepoint.** When an action throws a stored business `DomainException`,
  the service rolls back to the savepoint, checks the code with `isStored`, renders the response,
  and stores it. Taking the key lock first keeps it held until that transaction commits or rolls
  back; a rejected try-lock never reaches this stored-error path.
- **No deadlock with wallet locks (FR-3.3).** The key lock is always taken first and never
  waits, so it can't be part of a wait cycle.
- **Retries (FR-3.4).** Each attempt of `RetryOnConcurrencyFailure` is a new transaction, so the
  lock is released on rollback and taken again. Nothing leaks between attempts (NFR-REL-1).
- **Never session level here.** With HikariCP, a leaked session-level lock would stay on a pooled
  connection, and the re-entrant rule would then let an unrelated request "re-acquire" it.
- **Testing FR-2.5 (T3.12):** hold the first request on a wallet row lock from a second JDBC
  connection, send the duplicate, and expect 409 at once. `pg_locks` shows the advisory lock
  while the first request is blocked.
- **Repository placement.** All SQL lives in `repository` (architecture §3.1), so the try-lock
  belongs on `IdempotencyRepository` (T2.16).

## Related

- [[idempotency-keys]]: the overall idempotency pattern this lock serves
- [[postgresql-concurrency-control]]: row locks, isolation levels and the retry codes
- [[postgresql-savepoints]]: why the lock is taken before the savepoint
- [[testing-concurrency-in-java]]: how the FR-2.5 test holds the first request
- [[ledger-domain]]
