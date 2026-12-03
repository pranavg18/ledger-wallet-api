---
type: research
created: 2026-12-01
author: rudra-shroff06
tags: [postgresql, spring, jdbc, concurrency, retries]
requirements: [FR-3.4, NFR-REL-1, NFR-CON-1]
sources: [https://docs.oracle.com/en/java/javase/21/docs/api/java.sql/java/sql/SQLException.html, https://raw.githubusercontent.com/spring-projects/spring-framework/v7.0.10/spring-jdbc/src/main/resources/org/springframework/jdbc/support/sql-error-codes.xml, https://raw.githubusercontent.com/spring-projects/spring-framework/v7.0.10/spring-jdbc/src/main/java/org/springframework/jdbc/support/SQLErrorCodeSQLExceptionTranslator.java, https://docs.spring.io/spring-framework/docs/7.0.10/javadoc-api/org/springframework/dao/PessimisticLockingFailureException.html, https://docs.spring.io/spring-framework/docs/7.0.10/javadoc-api/org/springframework/dao/DeadlockLoserDataAccessException.html, https://www.postgresql.org/docs/17/errcodes-appendix.html]
---

# Deciding what to retry: SQLSTATE, not exception classes

**TL;DR:** FR-3.4 retries exactly two PostgreSQL errors, `40001` and `40P01`. The safe way to
recognise them is to read the SQLSTATE from the underlying `SQLException`. Spring's exception
classes group them with `55P03` (lock not available), which we must not retry.

## My takeaway

The obvious Spring answer is to catch `PessimisticLockingFailureException`, and Spring's own
Javadoc recommends handling that parent class. Reading the 7.0.10 source showed why we can't:
for PostgreSQL, the same family also contains `55P03`, which ADR-0006 deliberately doesn't retry.
The second surprise was that an `SQLException` has two chains, not one, so looking only at
`getCause()` can miss the code.

## Key ideas

- **Two chains in `SQLException`.** The JDK documents a "next exception" chain
  (`getNextException()`, used by drivers to report several errors) separate from the normal
  cause chain (`getCause()`). Each `SQLException` also carries a SQLSTATE string.
- **Spring's PostgreSQL table** (`sql-error-codes.xml`, 7.0.10) translates by SQLSTATE:
  `40001` is a "cannot serialize transaction" code, `40P01` a "deadlock loser" code and `55P03` a
  "cannot acquire lock" code.
- **Spring's classes** (`SQLErrorCodeSQLExceptionTranslator`, 7.0.10): `40001` becomes
  `CannotSerializeTransactionException`, `40P01` `DeadlockLoserDataAccessException` and `55P03`
  `CannotAcquireLockException`. All three are direct subclasses of
  `PessimisticLockingFailureException`. The first two are deprecated since 6.0.3 in favour of
  handling that parent.
- **Class 40 isn't uniformly retryable.** It also has `40002` (transaction integrity constraint
  violation) and `40003` (statement completion unknown). Retrying "anything starting with 40"
  could re-run a transaction whose outcome is unknown.

## Implications for our project

- **FR-3.4, ADR-0006 §4:** `PostgresConcurrencyFailureClassifier` walks the whole cause chain and,
  at each `SQLException`, the whole next-exception chain, and returns true only for `40001` or
  `40P01`. It does not use Spring's exception types, so a `55P03` or any `40002`/`40003` is
  never retried.
- **Where the check lives:** the classifier is in `repository`, behind
  `ConcurrencyFailureClassifier`, so the `service`-layer retry wrapper never touches JDBC types
  (NFR-MNT-1).
- **Retry from outside the transaction (NFR-REL-1):** every retried attempt is a fresh transaction
  through `TransactionTemplate`, so nothing from the failed attempt survives. A retry inside an
  aborted PostgreSQL transaction would fail anyway ([[postgresql-savepoints]]).
- **After the 4th failure:** 503 `CONCURRENCY_RETRY_EXHAUSTED`, with no idempotency record
  (FR-2.6), so the client can retry with the same key.
- **Tests:** `DefaultRetryOnConcurrencyFailureTest` drives the real classifier with `40001` and
  `40P01` wrapped in another exception (the cause chain), and checks that `55P03` is not retried.
  [[postgresql-fault-injection-with-triggers]] shows how `ConcurrencyIT` makes PostgreSQL raise
  the real codes end to end. **Gap:** no test puts the code only on `getNextException()`, so that
  branch of the classifier is untested. A small unit test should close it.
- **If Spring changes its mapping:** our behaviour doesn't change, because it depends only on the
  SQLSTATE PostgreSQL sends.

## Related

- [[postgresql-concurrency-control]]: where `40001` and `40P01` come from, and lock ordering
- [[spring-transaction-management]]: why the retry sits outside the transaction
- [[postgresql-fault-injection-with-triggers]]: producing these errors on demand in tests
- [[ledger-domain]]
