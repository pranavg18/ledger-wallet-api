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

## What worked

- The returned-status regression test failed for 404/409/422 before the fix; the focused service tests passed afterward.
- `./mvnw.cmd -q -DskipITs verify` passed. Script tests passed (5), the skill validator passed (5 skills), and the brain validator passed (42 notes).

## What remains

- Docker-backed integration tests remain for CI; local verification skipped ITs while Docker is unavailable.
- The API renderer bean and drift test are pending Pranav's follow-up after #104 merges. Its 201 response should use Aprajita's `TransactionView` so `systemAccount` flags match `GET /transactions/{id}`.
- HTTP replay/no-double-post coverage remains with T3.8/T3.9; the live in-flight duplicate scenario remains with T3.12.

## Human review

- Reviewed by: Pranav Goyal (@pranavg18), per the review ring; three non-blocking follow-ups are being addressed.
- PR: [#107](https://github.com/pranavg18/ledger-wallet-api/pull/107)

## Follow-ups

- After approved #104 merges, retarget/sync #107 to `main`, push the service follow-up and renderer integration, rerun CI, and wait for Pranav's approval.
- Keep issue #47 open until the PR is approved and merged.
