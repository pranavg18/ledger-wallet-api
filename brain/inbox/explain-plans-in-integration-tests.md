---
type: research
created: 2026-11-30
author: apps05
tags: [postgresql, testing, performance]
requirements: [NFR-PERF-3, FR-1.4, TQ-5, NFR-DB-3]
sources: [https://www.postgresql.org/docs/17/sql-explain.html, https://www.postgresql.org/docs/17/using-explain.html, https://www.postgresql.org/docs/17/runtime-config-query.html, https://www.postgresql.org/docs/17/sql-set.html]
---

# Testing a query's plan with EXPLAIN

**TL;DR:** `EXPLAIN (FORMAT JSON)` returns the plan PostgreSQL would use, without running the
query, in a form a test can check. On a tiny test table the planner rightly prefers a sequential
scan, so a test that wants to see the index has to discourage that with `SET LOCAL enable_seqscan
= off`, which lasts only for its own transaction. Assert the shape of the plan, not an index name.

## My takeaway

NFR-PERF-3 says a balance read must be a single-row lookup that doesn't scan the ledger. Until now
our evidence was "code review". I wanted a test that would fail if someone later computed the
balance from `ledger_entries`. My first version also asserted the plan used `wallets_pkey`, and it
failed: the planner picked `wallets_id_currency_key`, another unique index that also leads with
`id`. Both are one-row lookups, so the index name was the wrong thing to test.

## Key ideas

- **`EXPLAIN` only plans.** The statement runs only with `ANALYZE`, so a plain `EXPLAIN` is safe
  on any query. `FORMAT` can be `TEXT`, `XML`, `JSON` or `YAML`. The non-text forms hold the same
  information and are meant for programs to parse (sql-explain).
- **Small tables get sequential scans.** On a table of one disk page the planner nearly always
  chooses a sequential scan, indexes or not, because that page has to be read anyway. Costs aren't
  linear, so the plan can change as a table grows (using-explain).
- **`enable_seqscan = off` discourages, it can't forbid.** The planner avoids sequential scans if
  another method exists, but they can't be suppressed entirely (runtime-config-query).
- **`SET LOCAL` ends with the transaction,** committed or not, and outside a transaction block it
  only warns and does nothing (sql-set). So the setting has to be made inside the same transaction
  as the `EXPLAIN`.

## Implications for our project

- **NFR-PERF-3, FR-1.4:** in `JdbcRepositoriesIT`,
  `theBalanceReadIsAnIndexLookupThatNeverReadsTheLedger` runs `SET LOCAL enable_seqscan = off` and
  then `EXPLAIN (FORMAT JSON)` in one `TransactionTemplate`. It explains
  `JdbcWalletRepository.FIND_BY_ID`, the constant `findById` itself uses, and asserts an `Index
  Scan` on `wallets` with `Index Cond: (id = …)`, `Plan Rows: 1`, and no `ledger_entries` or
  `ledger_transactions` anywhere in the plan
  ([#101](https://github.com/pranavg18/ledger-wallet-api/pull/101)).
- **The test can fail.** Replacing the query with one that sums the balance from `ledger_entries`
  makes it fail, and the failure shows `ledger_entries` in the plan.
- **Test the query the code runs.** Exposing the SQL as a package-private constant means the test
  can't drift from the repository. A hand-copied query in the test could pass while the real one
  changed.
- **Use the app's own role and database.** The test runs as `ledger_app` on the Testcontainers
  database (TQ-5, NFR-DB-3). It passes with no extra grant, so the runtime role can both set
  `enable_seqscan` for its transaction and `EXPLAIN` the query (our own run, not from the sources).
- **Don't assert costs or index names.** Costs depend on statistics and table size, and an equal
  index can win. Assert what the requirement is about: which tables are read and how many rows.

## Related

- [[postgresql-concurrency-control]]: the other PostgreSQL behaviour our tests pin down
- [[testcontainers-isolated-postgresql-tests]]: the throwaway database the test runs on
- [[flyway-migrations-append-only-triggers]]: the `ledger_app` role the test connects as
- [[ledger-domain]]
