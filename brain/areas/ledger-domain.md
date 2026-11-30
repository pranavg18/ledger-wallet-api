---
type: moc
created: 2026-11-08
author: claude-code
tags: [moc, ledger]
requirements: [FR-1, FR-2, FR-3, FR-4, FR-5, NFR-SEC-1, NFR-SEC-4, NFR-USE-1]
---

# Ledger domain

This is an ongoing area: keeping the money correct. Every note about accounting rules,
transactions, concurrency, data integrity or the API's money-moving rules is linked from here.

## Core concepts

- [[double-entry-bookkeeping]]: transactions, entries, balancing, system accounts (FR-1, FR-4, FR-5)
- [[money-as-integer-minor-units]]: no floating point, BIGINT minor units (TQ-6)
- [[idempotency-keys]]: safe retries for money-moving requests (FR-2)
- [[reversals-refunds-adjustments]]: corrections are full reversals, never edits (FR-4.2)
- [[uuid-v4-v7-sequential-ids]]: public IDs, v4 vs. v7, and never ordering by ID (FR-1, FR-4.6)
- [[keyset-pagination-opaque-cursors]]: statements paged by `seq` with an opaque cursor (FR-1.5)

## Correctness under load

- [[postgresql-concurrency-control]]: row locks, lock ordering, deadlocks (FR-3)
- [[sqlstate-retry-classification]]: retry only 40001/40P01, read from the SQLSTATE (FR-3.4)
- [[postgresql-advisory-locks]]: the non-blocking idempotency key lock (FR-2.5)
- [[postgresql-savepoints]]: stored business errors and rollback boundaries (FR-2.6)
- [[spring-transaction-management]]: transaction boundaries and rollback (TQ-2)
- [[testing-concurrency-in-java]]: latches, executors and real parallel tests (TQ-4)
- [[postgresql-advisory-locks]]: the no-wait idempotency key lock, transaction-scoped only (FR-2.5)
- [[postgresql-savepoints]]: storing a rejection in the transaction that hit it (FR-2.6, FR-4.3)

## Integrity and audit

- [[flyway-migrations-append-only-triggers]]: append-only triggers and the role boundary (FR-4.1)
- [[tamper-evident-logs-hash-chains]]: the per-wallet HMAC chain and its limits (FR-4.6)
- [[hmac-sha256-in-java-jca]]: computing that HMAC in Java, one `Mac` per call (FR-4.6, NFR-SEC-3)
- [[spring-startup-checks-before-traffic]]: refusing a wrong key before the port opens (FR-4.6)
- [[ledger-reconciliation-strategies]]: full-scan checks in one snapshot (FR-5)
- [[jdbc-fetch-size-streaming]]: streaming the chain walk with a JDBC fetch size (NFR-PERF-2)
- [[explain-plans-in-integration-tests]]: testing the balance read's query plan (NFR-PERF-3)

## API input and errors

- [[jakarta-bean-validation-request-input]]: request validation (NFR-SEC-1, NFR-SEC-2)
- [[jackson-3-strict-request-parsing]]: Jackson 3's lenient defaults made strict (NFR-SEC-1)
- [[rfc-9457-problem-details]]: problem responses and error codes (NFR-USE-1)
- [[admin-endpoint-protection]]: the admin token on reversals and reconciliation (NFR-SEC-4)

## Decisions built on these notes

ADR-0004 (money), ADR-0005 (schema and sign convention), ADR-0006 (concurrency), ADR-0007
(idempotency), ADR-0008 (immutability and hash chain) and ADR-0009 (data access), in `docs/adr/`.
