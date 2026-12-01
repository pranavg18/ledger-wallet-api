---
type: ai-session
created: 2026-11-30
author: codex
tags: [ai-session, stage-3, concurrency, rollback]
requirements: [FR-2.5, FR-3.1, FR-3.2, FR-3.3, FR-3.4, FR-3.5, FR-4.3, TQ-2, TQ-4, NFR-CON-1, NFR-REL-1, NFR-REL-2]
---

# AI session: Rudra's T3.12 concurrency and rollback

**Tool / model:** Codex  
**Driver:** @rudra-shroff06  
**Goal:** Add real PostgreSQL integration coverage for T3.12 without changing production code.

## What was done

- Added `ConcurrencyIT` with real HTTP requests against Testcontainers PostgreSQL. It covers 50 concurrent debits, the exact 9000-then-two-6000 serial outcome, transaction-level retries for SQLSTATE 40001 and 40P01, unrelated-wallet progress under a held row lock, in-flight idempotency duplicates, concurrent reversals, a failure after the first ledger entry, and reading committed state from a fresh application context.
- Repeated the contention scenarios three times and used PostgreSQL lock state to coordinate the in-flight duplicate case. The test pool is sized for the concurrent clients and separate lock-holder connections.
- Restored the two traceability references from [#149](https://github.com/pranavg18/ledger-wallet-api/pull/149), applied the Stage 2 notes updates from [#150](https://github.com/pranavg18/ledger-wallet-api/pull/150), and added T3.12 evidence to the traceability matrix.
- No production code changed.

## What worked

- The focused `ConcurrencyIT` run passed: 8 tests, zero failures or errors.
- Full `./mvnw verify` passed: 212 unit tests, 171 integration tests, coverage checks and Spotless. Docker Desktop was available through Testcontainers' Windows named-pipe connection.
- `python scripts/validate_brain.py` passed with zero problems; `python scripts/validate_skills.py` passed all five skills; `git diff --check` passed.

## What needed correction

- The first full verification caught formatting issues in the new Java test. `spotless:apply` corrected them; the focused suite and subsequent full verification passed.
- The traceability and notes PRs were still open while this work was being completed. Their exact PR heads were incorporated into this task branch so their changes are preserved and can merge independently without losing the new evidence.

## Follow-ups

- Request the primary ring review on the T3.12 PR and address any review feedback.
- CI must pass on the pushed branch before T3.12 is considered complete.

## Related notes

- [[postgresql-concurrency-control]]
- [[postgresql-advisory-locks]]
- [[testing-concurrency-in-java]]
- [[spring-transaction-management]]
- [[ai-session-2026-11-30-rudra-notes-audit]]
