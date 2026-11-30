---
type: ai-session
created: 2026-11-28
author: claude-code
tags: [ai-session, stage-2, idempotency, concurrency]
requirements: [FR-2.5, FR-2.6, FR-2.7, FR-3.3, FR-3.4, SK-5, TQ-7]
---

# AI session: Rudra's Stage 2 design work

**Tool / model:** Claude Code (Opus 5.5)
**Driver:** @rudra-shroff06
**Goal:** Draft ADR-0007 and ADR-0006 (T2.5), update `simulate-transfer` to the final contract
(T2.7), draw the sequence diagrams (T2.6) and write two Stage 2 brain notes.
Issues [#30](https://github.com/pranavg18/ledger-wallet-api/issues/30),
[#31](https://github.com/pranavg18/ledger-wallet-api/issues/31),
[#32](https://github.com/pranavg18/ledger-wallet-api/issues/32)

## What was done

- **ADR-0007** (idempotency keys, [#43](https://github.com/pranavg18/ledger-wallet-api/pull/43)):
  the key space, fingerprint, non-blocking key lock, savepoint flow, stored statuses, the
  `idempotency_keys` table and the hourly purge. It cites [[idempotency-keys]].
- **ADR-0006** (lock order, isolation, retries,
  [#65](https://github.com/pranavg18/ledger-wallet-api/pull/65)): READ COMMITTED, one
  `ORDER BY id FOR UPDATE` statement, checks under the lock, and retries of `40001`/`40P01`
  outside the transaction. It cites [[postgresql-concurrency-control]] and
  [[spring-transaction-management]].
- **`simulate-transfer`** ([#66](https://github.com/pranavg18/ledger-wallet-api/pull/66)):
  updated to `docs/openapi.yaml` and dry-run against a throwaway in-memory stub of the contract.
- **Sequence diagrams** ([#78](https://github.com/pranavg18/ledger-wallet-api/pull/78)): transfer,
  reversal and reconciliation, drawn from Pranav's T2.10 request pipeline.
- **Brain notes:** [[postgresql-advisory-locks]] and [[postgresql-savepoints]], on the two
  PostgreSQL features ADR-0007 depends on.

## What worked

- Checking every claim against a primary source before writing it: PostgreSQL 17 docs (advisory
  locks, savepoints, `SELECT … FOR UPDATE` ordering, error codes), the IETF Idempotency-Key draft,
  RFC 9110 and the HikariCP README.
- The contract-stub dry run found a real defect. The old script sent a `reference` field the
  deposit schema doesn't allow (`additionalProperties: false`), so it could never have passed
  against the real API. A deliberately unsafe stub mode confirmed that the race checks fail when
  locking is missing.
- Drawing the diagrams from the pipeline and ADRs, rather than from the Stage 1 draft, removed the
  old "insert the key first" flow that contradicted FR-2.5.

## What failed / needed correction

- Pranav asked to drop an optional `UNIQUE` on `ledger_transactions.idempotency_key`. After the
  24 h purge (FR-2.7) a key may legitimately appear on a second transaction, and the constraint
  would have turned that into a 500.
- The three ADR PRs all added rows to `docs/adr/README.md`, so the index conflicted on every
  merge. We agreed a merge order and kept every row in number order.
- `validate_skills.py` couldn't run locally because PyYAML isn't installed. I checked its rules by
  hand and relied on CI.
- The Mermaid diagrams couldn't be rendered locally, so they were checked on GitHub's rendering of
  the pushed branch.
- I first said new notes would go straight into `resources/`. `_schema.md` and `brain-ingest`
  put them in `inbox/`, and `brain-refine` files them later, so that is where they went.

## Human review

- Reviewed by: Rudra (driver), Pranav (ADR-0006, ADR-0007, T2.7, T2.6), Aprajita (ADR-0006,
  ADR-0007 cross-checks against ADR-0005)
- PRs: [#43](https://github.com/pranavg18/ledger-wallet-api/pull/43),
  [#65](https://github.com/pranavg18/ledger-wallet-api/pull/65),
  [#66](https://github.com/pranavg18/ledger-wallet-api/pull/66),
  [#78](https://github.com/pranavg18/ledger-wallet-api/pull/78)

## Follow-ups

- T2.16: freeze `IdempotencyService`, `IdempotencyRepository` (with the try-lock),
  `RetryOnConcurrencyFailure` and the purge job.
- T3.2: keep `P0001` (ADR-0008 trigger errors) out of the savepoint's business-rejection mapping,
  so they stay 500 and are never stored.
- T3.15: size the Hikari pool for NFR-PERF-1's 20 clients (the default is 10).
- T3.16: make `simulate-transfer` exit 2 cleanly when no server is running, instead of printing a
  `URLError` traceback.
