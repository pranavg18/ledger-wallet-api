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

- Added a repository-specific exception for duplicate idempotency-record primary keys and one retry in a fresh transaction, so a concurrent winner's stored response can be replayed (ADR-0007 Ã‚Â§3, step 6).
- Added a unit test for the one-retry-and-replay behavior and a PostgreSQL integration test asserting SQLSTATE `23505` and constraint `idempotency_keys_pkey`.
- Added an HTTP integration test that checks missing and valid keys on the configured deposit, transfer and reversal paths using test-only endpoint handlers until the business controllers land.
- Asserted that the advisory-lock integration test runs as `ledger_app` and updated FR-2.5/FR-2.6 traceability evidence.
- Applied Pranav's #107 follow-ups: only returned 201 responses are stored; thrown domain rejections are rendered and stored only when `IdempotencyService.isStored` accepts their code, after rolling back to the savepoint.

## What worked

- The returned-status regression test failed for 404/409/422 before the fix, then the focused service tests and `./mvnw.cmd -q -DskipITs verify` passed.

## What failed / needed correction

- Full Docker-backed integration tests remain pending the promised API renderer bean and CI; local `-DskipITs` verification passed.
- The script tests passed (5), the skill validator passed (5 skills), and the brain validator passed (42 notes).
## What failed / needed correction

- The new HTTP integration test compiled locally but its Docker-backed run is left to CI and the later local Docker check, as agreed.
- The actual transfer and reversal controllers are not present yet, so HTTP replay/no-double-post scenarios remain for T3.8/T3.9; the real in-flight duplicate scenario remains for T3.12.

## Human review

- Reviewed by: Pranav Goyal (@pranavg18), per the review ring; three non-blocking follow-ups are being addressed.
- PR: [#107](https://github.com/pranavg18/ledger-wallet-api/pull/107)

## Follow-ups

- Push the service follow-up after the API renderer bean is available; then wait for CI to run the full integration suite.
- After approved #104 merges, retarget/sync #107 to `main` and rerun CI. Pranav owns the API renderer and drift test; its 201 response must use Aprajita's `TransactionView` so `systemAccount` flags match `GET /transactions/{id}`.
- Add HTTP replay/no-double-post coverage with T3.8/T3.9 and the live in-flight concurrency case with T3.12.
- Keep issue #47 open until the PR is approved and merged.
