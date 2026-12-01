# Changelog

All notable changes to this project are documented here.
Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versioning: [SemVer](https://semver.org/).
Each stage submission is tagged (`v0.1.0` = Stage 1, `v0.2.0` = Stage 2, `v0.3.0` = Stage 3, `v1.0.0` = final).

## [Unreleased]

## [1.0.0] - 2026-12-01

### Added
- SRS v1.4 and accepted ADR-0013 record the final local deployment target (TBD-3).

### Changed
- Bruno demo requests: `Transfer` keeps its key for the new `Replay transfer`, `Reverse transaction`
  targets the saved transfer instead of the deposit, and new `Concurrent transfer` and
  `Reverse transaction again` requests cover the FR-3 and FR-4.3 demo steps (T4.1).

## [0.3.0] - 2026-12-01

### Changed
- `simulate-transfer` gives a clear diagnostic when the API is unavailable and reports a rejected
  reconciliation using its problem code (T3.16, TQ-8).
- T3.2 now wires the API `StoredResponseRenderer` to the shared RFC 9457 problem writer for stored domain rejections (FR-2.6).
- T3.2 rejects advisory-lock calls outside an active transaction and uses the repository-standard `JdbcClient` and UTC timestamp mapping (FR-2.5).
- Reconciliation's `checkedAt` and the time stored with the FR-4.6 key check now come from the
  shared `Clock` bean instead of the system time, so tests can fix them (C-4, FR-4.6, FR-5).

### Added
- T3.12 PostgreSQL concurrency and rollback tests cover in-flight conflicts, retry exhaustion,
  parallel postings, failed-transaction rollback and restart durability.
- T3.16 `simulate-transfer` evaluated end to end against the real API: every check passes, and the
  run is recorded in `docs/testing.md` (SK-5, TQ-7).
- T3.8 transfers: idempotent `POST /api/v1/transfers` with FR-2.9 rejection order, transaction-view
  response rendering, SQLSTATE retry handling and endpoint coverage (FR-2.8, FR-2.9, FR-3.4).
- T3.9 reversals: admin-protected, idempotent reversal requests with mirrored entries, eligibility
  and funds-order checks, replay coverage and user-guide / Bruno examples (FR-4.2 to FR-4.4).
- Ledger integrity test (T3.14): a seeded random mix of deposits, transfers and reversals checked
  step by step against a reference model and a full reconciliation.
- Security and negative suite (T3.13): invalid amounts, malformed IDs, SQL-injection probes,
  duplicate keys, overlong text and admin routes without a valid token are all rejected, with row
  counts and balances unchanged. Reconciliation during live transfers reports `BALANCED` every
  run (FR-5.1).
- Deposits retry the whole idempotency transaction after a deadlock or serialization failure, like
  transfers, and return 503 `CONCURRENCY_RETRY_EXHAUSTED` after four attempts (FR-3.4).
- Deposits and transaction reads (T3.7): `POST /api/v1/deposits`, idempotent through the T3.2
  service with byte-identical replays, and `GET /api/v1/transactions/{id}` with every entry and the
  `systemAccount` flag. Both are in CI's OpenAPI drift check, with a Bruno deposit and replay.
- Posting engine (T3.1): `DefaultLedgerPostingService` locks every wallet in one ordered statement,
  runs the FR-2.9 and FR-4.3/4.4 checks under the lock, chains each entry's HMAC and writes the
  transaction, entries and balances in the caller's transaction.
- Users and wallets (T3.6): create a user and a wallet, read a wallet's cached balance, page its
  entries with an opaque cursor, and system funding accounts created at startup and hidden from
  the API. JDBC implementations of the user, wallet and ledger repositories. A query-plan test
  shows the balance read is one index lookup on `wallets` that never reads the ledger (NFR-PERF-3).
- CI compares every public operation in the generated OpenAPI contract against the reviewed YAML
  and validates a captured reconciliation 401 response (NFR-DOC-1).
- T3.2 idempotency key validation, canonical request fingerprints, PostgreSQL response storage and
  advisory locking, transactional replay and 24-hour purge, with unit and integration coverage
  (FR-2.2 to FR-2.7, FR-2.10).
- Money-moving requests log the operation, outcome and committed transaction ID where available,
  including successful replays (NFR-OBS-2).
- A PostgreSQL laptop benchmark completed 1,000 timed transfers with 20 clients at 69.56 ms p95
  against the 200 ms target (NFR-PERF-1).

### Fixed
- The HTTP logging tests wait for the transfer, reversal and admin-rejection log lines before
  checking the captured output (D-4).

## [0.2.0] - 2026-12-01

### Changed
- OpenAPI 3.1 contract documents the error catalogue and the decisions for Stage 3 drift checks (T2.12).
- T2.16 idempotency contract now stores only explicitly selected domain errors, rendered through the API boundary, and documents its transaction and savepoint requirements (FR-2.6).

### Added
- T2.16 idempotency repository, service and retry contracts (FR-2.2 to FR-2.7, FR-2.10, FR-3.4).
- Flyway `V1` migration: the six ledger tables, every NFR-DB-2 constraint, append-only triggers,
  and separate owner and runtime database roles, with integration tests for each (T2.3).
- Added component, class, and sequence diagrams and documented the request pipeline.
- Frozen posting and repository interfaces and added the shared end-to-end HTTP test base
  for the wallet and ledger endpoints (T2.16).
- Refined the knowledge vault, recorded the brain-refine and brain-query evaluations,
  and dry-ran simulate-transfer against the published OpenAPI contract.
- Issue-linked traceability for every SRS v1.3 requirement (T2.15).
- Stage 2 deployment diagram for local development and the CI test environment (T2.13).
- Development HMAC key handling in the `local-check` skill (T2.14).

## [0.1.0] - 2026-11-28

### Added
- Stage 1 repository skeleton: Spring Boot 4.1 / Java 21 / Maven project with PostgreSQL, Flyway
  and Testcontainers.
- `Money` value object using integer minor units, with unit tests (TQ-6).
- Health-check smoke integration test against an isolated PostgreSQL container (TQ-5).
- Team-approved SRS v1.3 and its PDF, ADR-0001 to ADR-0004, development plan,
  traceability matrix and test plan.
- Second-brain Obsidian vault (`brain/`) with PARA folders, schema, templates, index, log,
  19 research notes, and the Stage 1 review.
- Agent Skills: `brain-ingest`, `brain-refine`, `brain-query`, `local-check`, `simulate-transfer`.
- Three passing Stage 1 `brain-ingest` evaluations with results linked from the traceability matrix.
- GitHub Actions CI: build, lint, tests, secret scanning, SKILL.md and brain-note validation.
  The skill validator parses YAML frontmatter and CI runs regression tests for malformed input.
- `AGENTS.md`, contribution guide, PR and issue templates.
