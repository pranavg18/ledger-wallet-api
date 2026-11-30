---
type: research
created: 2026-11-30
author: pranavg18
tags: [postgresql, jdbc, spring, performance, reconciliation]
requirements: [NFR-PERF-2, FR-5.1, FR-5.5]
sources: [https://jdbc.postgresql.org/documentation/query/, https://docs.spring.io/spring-framework/docs/7.0.10/javadoc-api/org/springframework/jdbc/core/simple/JdbcClient.StatementSpec.html, https://docs.spring.io/spring-framework/docs/7.0.10/javadoc-api/org/springframework/jdbc/core/RowCallbackHandler.html]
---

# Streaming large result sets with PostgreSQL JDBC

**TL;DR:** By default the PostgreSQL JDBC driver reads a query's whole result into memory before
your code sees the first row. With a fetch size above zero, autocommit off, a forward-only result
and a single statement, it reads the rows in batches through a cursor instead. Reconciliation
uses that, plus one ordered query in place of one query per wallet, to verify 100,000 entries in
about half a second with flat memory (NFR-PERF-2).

## My takeaway

I first walked the hash chains with one query per wallet. It was fine with 1,001 wallets and
took 19.6 s with 50,001. The data was the same 100,000 entries both times, so the cost wasn't the
rows: it was 50,001 round trips. Fetch size is the second half of the fix. One big query is only
safe if the driver doesn't load all of it at once.

## Key ideas

- **Default: everything at once.** The driver collects the entire result before returning it.
- **Cursor mode:** `setFetchSize(n)` with `n > 0` makes the driver keep only a block of `n` rows
  and fetch the next block as you read. `setFetchSize(0)` switches back to loading everything.
- **The driver only uses a cursor when all of these hold**, and otherwise it quietly falls back
  to loading the whole result, with no error:
  - the connection uses the V3 protocol (the default since PostgreSQL 7.4);
  - the connection is **not in autocommit mode**, because the server closes cursors when a
    transaction ends;
  - the result set is `TYPE_FORWARD_ONLY` (the default), so you can't scroll back;
  - the query is a single statement, not several separated by semicolons.
- **One open result per statement.** Running another query on the same `Statement` closes the
  result you are reading, so a query made while reading needs a statement of its own.
- **Spring `JdbcClient`:** `withFetchSize(int)` applies the fetch size to the statement's query
  (since Spring 7.0). `query(RowCallbackHandler)` hands each row to the callback and builds no
  list, unlike `query(...).list()`.
- **`RowCallbackHandler`** is called once per row, is usually stateful (it keeps its own running
  result), and must not call `ResultSet.next()` itself.

## Implications for our project

- **NFR-PERF-2:** `ReconciliationQueries.forEachChainEntry` is one query over every entry,
  `ORDER BY wallet_id, seq`, which the `UNIQUE (wallet_id, seq)` index serves. It's read with
  `withFetchSize(2_000)` into a `RowCallbackHandler` that feeds `HmacHashChainService`'s
  `Walker` ([#100](https://github.com/pranavg18/ledger-wallet-api/pull/100)). Our measurement on
  an M3 laptop: 50,001 wallets went from 19.6 s to 0.59 s, and 1,001 wallets from 0.88 s to
  0.52 s. The 50,001 per-wallet queries had cost about 0.37 ms each, roughly 18.7 s in total.
- **It only streams inside a transaction.** The walk runs inside `ReconciliationService`'s single
  read-only REPEATABLE READ transaction (FR-5.1), so autocommit is off and the cursor works.
  Called from autocommit code, the same method would silently load every entry into memory. Its
  Javadoc says it must run inside the caller's snapshot, and that rule now matters for memory as
  well as for consistency.
- **Test both shapes.** `ReconciliationPerformanceFewWalletsIT` (long chains) never showed the
  per-query cost. Only `ReconciliationPerformanceManyWalletsIT` (short chains) did. Any future
  full scan, such as an export, should be tested with many small groups as well as a few big ones.
- **Group in SQL, not in Java.** Because rows arrive ordered by `(wallet_id, seq)`, the walker
  only keeps the previous HMAC and the expected `seq`, and restarts when the wallet changes.
  Memory doesn't grow with the ledger.
- **Measure after `VACUUM ANALYZE`.** Our own observation, not from these sources: straight after
  a bulk load the long-chain shape took about 12 s, until autovacuum caught up. The performance
  ITs run `VACUUM ANALYZE` first, so they measure a live ledger's steady state.

## Related

- [[ledger-reconciliation-strategies]]: what reconciliation checks, and why one snapshot
- [[tamper-evident-logs-hash-chains]]: the per-wallet chains this walk verifies
- [[postgresql-concurrency-control]]: REPEATABLE READ snapshots
- [[spring-transaction-management]]: the `TransactionTemplate` that keeps autocommit off
- [[testcontainers-isolated-postgresql-tests]]: how the 100,000-entry ITs get their own database
- [[ledger-domain]]
