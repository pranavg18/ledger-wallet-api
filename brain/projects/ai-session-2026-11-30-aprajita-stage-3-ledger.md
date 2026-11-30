---
type: ai-session
created: 2026-11-30
author: claude-code
tags: [ai-session, stage-3, ledger, posting-engine, deposits]
requirements: [FR-1.4, FR-1.5, FR-1.6, FR-4.7, FR-3.4, NFR-PERF-3, NFR-INT-1, NFR-DOC-1, NFR-OBS-2, TQ-8]
---

# AI session: Aprajita's Stage 3 ledger core, users, wallets and deposits

**Tool / model:** Claude Code (Claude Opus 5.5)
**Driver:** Aprajita Agarwal
**Goal:** Land my Stage 3 work on `main`: the interface freeze (T2.16), users and wallets (T3.6),
the posting engine (T3.1), deposits and transaction reads (T3.7) and the ledger integrity test
(T3.14). Review teammates' PRs in the ring and keep the brain filed.
Issues [#41](https://github.com/pranavg18/ledger-wallet-api/issues/41),
[#51](https://github.com/pranavg18/ledger-wallet-api/issues/51),
[#46](https://github.com/pranavg18/ledger-wallet-api/issues/46),
[#52](https://github.com/pranavg18/ledger-wallet-api/issues/52),
[#59](https://github.com/pranavg18/ledger-wallet-api/issues/59)

## What was done

- **Merged in order, each with a merge commit:**
  - [#98](https://github.com/pranavg18/ledger-wallet-api/pull/98): the posting-engine and
    repository interfaces;
  - [#101](https://github.com/pranavg18/ledger-wallet-api/pull/101): users, wallets, cursor-paged
    statements, startup system accounts, the JDBC repositories, and a query-plan test for the
    balance read ([[explain-plans-in-integration-tests]]);
  - [#102](https://github.com/pranavg18/ledger-wallet-api/pull/102): `DefaultLedgerPostingService`,
    one ordered lock, the ADR-0006 §3 checks under it, the HMAC chain;
  - [#103](https://github.com/pranavg18/ledger-wallet-api/pull/103): `GET /transactions/{id}`, the
    deposit service and `POST /api/v1/deposits` on Rudra's idempotency service;
  - [#125](https://github.com/pranavg18/ledger-wallet-api/pull/125): `LedgerIntegrityIT`, 400
    seeded random postings checked against a model, with reconciliation every 100 steps.
- **OpenAPI drift (NFR-DOC-1):** `@ProblemResponses` and `@IdempotentOperation` plus `@Schema` rules
  on the DTOs, so CI compares the five user, wallet, transaction and deposit operations with the
  contract.
- **Brain:** a `brain-refine` pass that filed eight inbox notes
  ([#127](https://github.com/pranavg18/ledger-wallet-api/pull/127)), and
  [[keyset-pagination-opaque-cursors]] and [[explain-plans-in-integration-tests]].
- **Reviews in the ring:** teammates' PRs including Tanuj's #120, #134, #135, #136, #138 and #140,
  and Rudra's #121, each built or checked locally before approving.

## What worked

- **Every important test was checked by breaking the code.** Chaining each entry from genesis
  failed the round-trip and deadlock tests; summing the balance from `ledger_entries` failed the
  query-plan test. For Tanuj's #138, `ArchitectureTest` was run on `main` plus the transfer branch
  without the fix first, to reproduce #137, then with it.
- **Merging `main` locally before every push.** It caught the `ReconciliationServiceIT` type
  rename, `ArchitectureTest`'s `api` → `repository` rule, and traceability rows edited on both
  sides. Resolutions were compared against backup branches before pushing.
- **Copying shared code byte for byte.** The deposit endpoint took Rudra's `renderTransaction`
  change to the two renderer files exactly as on his branch, so #121 merged without conflict.
- **Checking a claim before reviewing it.** Teammates' numbers, links and "CI is green" were
  rechecked: test counts against `.bru` files, links against the tree, and a full build of each
  branch merged with `main`.

## What failed / needed correction

- **A test that depended on the shared database (#101).** Looking up every system account broke
  in CI when another test's `QAA` currency was in the same database. The lookup now takes one
  currency, with a regression test.
- **Layering (#101).** The statement page first returned a repository type to `api`; #77's
  `ArchitectureTest` failed it, and the service now returns its own `StatementLine`.
- **Check order (#98).** `CANNOT_REVERSE_REVERSAL` was first checked before the lock. Rudra pointed
  to ADR-0006 §3, and both FR-4.3 checks now run under the lock, before the funds check.
- **A 500 instead of a 404 (#103).** A client naming the system account in a deposit failed inside
  `PostingCommand`. The unit test caught it, and it is a 404 now.
- **Wrong assumptions, caught by running the code:** the query-plan test first expected
  `wallets_pkey` but PostgreSQL chose another unique index on `id`; the drift check showed about
  ten differences per operation before the annotations; springdoc writes `minLength: 0` for
  `@Size(max = 255)`.
- **A missing dependency for deposits.** `RetryOnConcurrencyFailure` had no implementation on
  `main`, so deposits shipped without the FR-3.4 wrapper; it is a follow-up once #121 merges.
- **Process slips by the AI:** a stray `git stash` (restored by its commit ID), a click that opened
  GitHub's base-branch menu (closed without a change), and a PR-description edit that only saved on
  the second try. Each was checked on the page afterwards.

## Human review

- Reviewed by: Rudra (#98, #101, #102, #103, #125) and Pranav (#98, plus review comments on #102).
  #127 is waiting for review.
- PR: #98, #101, #102, #103, #125, #127.

## Follow-ups

- Wrap the deposit's `idempotency.execute` in `RetryOnConcurrencyFailure` once #121 is on `main`,
  with a test that a 40001 is retried and posts once (FR-3.4).
- #121 follow-ups for Rudra: the transfer's transaction ID in the money-request log (NFR-OBS-2) and
  transfers in the drift check.
- Log the `QAA` test-database defect in the defect log (TQ-8).
- File this note and the two research notes in the next `brain-refine` run.
