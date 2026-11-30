---
type: ai-session
created: 2026-11-29
author: codex
tags: [ai-session, stage-3, idempotency]
requirements: [FR-2.5, FR-2.6]
---

# AI session: Rudra's T3.2 idempotency follow-up

**Tool / model:** Codex
**Driver:** @rudra-shroff06
**Goal:** Close the remaining review follow-ups for T3.2 on [PR #107](https://github.com/pranavg18/ledger-wallet-api/pull/107).

## What was done

- Added a repository-specific exception for duplicate idempotency-record primary keys and one retry in a fresh transaction, so a concurrent winner's stored response can be replayed (ADR-0007 section 3, step 6).
- Added a unit test for the one-retry-and-replay behavior and a PostgreSQL integration test asserting SQLSTATE `23505` and constraint `idempotency_keys_pkey`.
- Added an HTTP integration test that checks missing and valid keys on the configured deposit, transfer and reversal paths using test-only endpoint handlers until the business controllers land.
- Asserted that the advisory-lock integration test runs as `ledger_app` and updated FR-2.5/FR-2.6 traceability evidence.
- Updated the storage rule: only returned 201 responses are stored directly; thrown domain rejections are rendered and stored only when `IdempotencyService.isStored` accepts their code, after savepoint rollback.
- Resolved the conflict with #104 by keeping both AI-session log entries.
- Fixed #107's missing `StoredResponseRenderer` bean by adding the API renderer over the shared RFC 9457 problem writer, with integration coverage for business and validation failures.
- Added a PostgreSQL integration regression test for the `IdempotencyRepository.tryLock` active-transaction contract, and updated the repository to use `JdbcClient` plus UTC `OffsetDateTime` timestamp parameters.

## What worked

- The returned-status regression test failed for 404/409/422 before the fix; the focused service tests passed afterward.
- `./mvnw.cmd -q -DskipITs verify` passed. Script tests passed (5), the skill validator passed (5 skills), and the brain validator passed (42 notes).
- After Docker Desktop was installed, `./mvnw.cmd verify` passed with Docker-backed integration tests (106 ITs) and Spotless; all three Python validators passed.
- The new FR-2.5 regression test failed before the transaction guard was implemented, reproducing the review finding.

## What remains

- Pranav opened #123 for the `ErrorCode` drift test; it remains his work. The T3.8 success renderer in #121 uses Aprajita's `TransactionView` for the 201 system-account flags.
- HTTP replay/no-double-post coverage remains with T3.8/T3.9; the live in-flight duplicate scenario remains with T3.12.

## Human review

- Reviewed by: Pranav Goyal (@pranavg18), per the review ring. He requested the transaction guard and retarget to `main`; both are being addressed. Clock consolidation is deferred pending alignment with Aprajita and merge of #98.
- PR: [#107](https://github.com/pranavg18/ledger-wallet-api/pull/107)

## Follow-ups

- #104 has merged. The renderer fix is on #107. Push the review corrections, retarget to `main`, rerun CI and ask Pranav to re-review.
- Keep issue #47 open until the PR is approved and merged.
