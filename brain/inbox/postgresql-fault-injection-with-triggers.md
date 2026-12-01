---
type: research
created: 2026-12-01
author: rudra-shroff06
tags: [postgresql, testing, concurrency, rollback]
requirements: [FR-3.4, NFR-REL-1, TQ-2, TQ-4]
sources: [https://www.postgresql.org/docs/17/plpgsql-errors-and-messages.html, https://www.postgresql.org/docs/17/transaction-iso.html, https://www.postgresql.org/docs/17/functions-sequence.html, https://www.postgresql.org/docs/17/sql-createfunction.html, https://www.postgresql.org/docs/17/errcodes-appendix.html]
---

# Injecting database failures in tests with PL/pgSQL triggers

**TL;DR:** To prove that retries and rollbacks really work, make PostgreSQL itself fail: a
`BEFORE INSERT` trigger that runs `RAISE EXCEPTION … USING ERRCODE = '40001'` produces a genuine
serialization failure with the right SQLSTATE, through the real driver and the real transaction.
A sequence counts the attempts, because a sequence's value is not undone when the transaction rolls
back.

## My takeaway

For T3.12 I wanted the FR-3.4 retry tested against PostgreSQL, not a Java mock, because the retry
depends on what the driver actually puts in the `SQLException`. Real `40001` errors need REPEATABLE
READ or SERIALIZABLE, for example a REPEATABLE READ transaction updating a row that another
transaction changed and committed after it began. Our money movement runs at READ COMMITTED
(ADR-0006), and real deadlocks are hard to produce on demand. A trigger can raise either
code on exactly the request I choose and as many times as I choose. The part that surprised me:
I first thought of counting attempts in a table, but every failed attempt rolls its insert back, so
the count would never move. A sequence is the one counter that survives the rollback.

## Key ideas

- **`RAISE EXCEPTION … USING ERRCODE`** sets the SQLSTATE, either by condition name
  (`'serialization_failure'`) or as the five-character code (`'40001'`). Without an `ERRCODE`, the
  error is `P0001` (`raise_exception`). The docs also allow codes that aren't predefined.
- **An exception aborts the transaction.** Anything the statement had done is rolled back with
  it, so the failure looks to the application exactly like a real one.
- **Sequences are not transactional.** The PostgreSQL docs say a value obtained by `nextval` is
  not reclaimed if the transaction later aborts, and `setval` changes aren't undone by a rollback
  either. That's why a sequence can count attempts across failed transactions.
- **`SECURITY DEFINER`** runs the function with its owner's privileges, so a trigger fired by a
  restricted role can still call `nextval` on a sequence that role can't update. The docs advise
  setting `search_path` to exclude schemas untrusted users can write, and to list `pg_temp` last,
  because the temporary schema is otherwise searched first.
- **Class 40 is "Transaction Rollback":** `40000`, `40001` serialization failure, `40002`
  transaction integrity constraint violation, `40003` statement completion unknown and `40P01`
  deadlock detected.

## Implications for our project

- **FR-3.4 (T3.12):** `ConcurrencyIT.retriesPostgresSerializationAndDeadlockFailuresFromFreshTransactions`
  installs a trigger on `ledger_transactions` that raises `40001` three times and then lets the
  fourth attempt succeed, and another that raises `40P01` four times, which must end in 503
  `CONCURRENCY_RETRY_EXHAUSTED`. The sequence's final value proves how many attempts ran.
- **NFR-REL-1, TQ-2:** a second trigger raises `P0001` on the second `ledger_entries` insert, so
  a transfer fails halfway. The test then checks that no transaction, entry, balance change or
  idempotency record survived. That is the same `P0001` ADR-0008's append-only triggers raise,
  and it must be a 500 that stores nothing (FR-2.6).
- **Keep the trigger narrow.** It fires only for one test's idempotency key, so other tests sharing
  the database are unaffected, and the test drops it afterwards. It is created as `ledger_owner`
  in the test only. Nothing like it belongs in a migration.
- **Test-only shortcut:** our test function sets `search_path = pg_catalog, public` without
  `pg_temp` last. That is fine in a throwaway Testcontainers database, but any `SECURITY DEFINER`
  function that ever reaches a migration must follow the docs' advice.
- **What it doesn't prove:** an injected `40001` tests our handling, not that PostgreSQL raises
  `40001` in a real race. Real lock behaviour is covered by the parallel tests in `ConcurrencyIT`
  and `PostingEngineIT`.

## Related

- [[sqlstate-retry-classification]]: how the retry wrapper recognises these codes
- [[testing-concurrency-in-java]]: the latch-based parallel tests these complement
- [[postgresql-concurrency-control]]: where real `40001` and `40P01` come from
- [[flyway-migrations-append-only-triggers]]: the production triggers that raise `P0001`
- [[engineering-process]]
