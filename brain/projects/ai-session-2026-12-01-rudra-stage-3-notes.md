---
type: ai-session
created: 2026-12-01
author: claude-code
tags: [ai-session, stage-3, concurrency, retries]
requirements: [FR-3.4, NFR-REL-1, TQ-2]
---

# AI session: Rudra's Stage 3 notes and the T3.12 sync

**Tool / model:** Claude Code (Opus 5.5)
**Driver:** @rudra-shroff06
**Goal:** Merge #149 and #150, sync #151 (T3.12) with main using Pranav's traceability rules, and
write Rudra's two Stage 3 research notes from what T3.12 taught.
[Issue #57](https://github.com/pranavg18/ledger-wallet-api/issues/57),
[Issue #64](https://github.com/pranavg18/ledger-wallet-api/issues/64)

## What was done

- Merged [#149](https://github.com/pranavg18/ledger-wallet-api/pull/149) and
  [#150](https://github.com/pranavg18/ledger-wallet-api/pull/150). #150 needed main merged in
  first, because #155 also appended to `brain/log.md`.
- Synced [#151](https://github.com/pranavg18/ledger-wallet-api/pull/151) with main. The brain
  maps were rebuilt from main plus the T3.12 link, and a duplicated advisory-lock/savepoint pair
  in [[ledger-domain]] was removed. Traceability follows Pranav's rules, with FR-3.3 stating that
  opposite-direction transfers are covered only by `PostingEngineIT`. A full local `./mvnw verify`
  passed: 212 unit tests and 181 integration tests, with `ConcurrencyIT` 8/8.
- Wrote [[postgresql-fault-injection-with-triggers]] and [[sqlstate-retry-classification]] from
  the PostgreSQL 17 docs, the JDK 21 Javadoc and Spring Framework 7.0.10's source.

## What worked

- Reading Spring's actual 7.0.10 translator source instead of guessing. It showed that
  `PessimisticLockingFailureException` also covers `55P03`, which explains why the classifier
  reads the SQLSTATE.
- Checking each note's claims against our code before writing them down.

## What failed / needed correction

- The first draft of the retry note said the classifier's tests cover both `SQLException`
  chains. The tests only cover the cause chain, so the note now records the
  `getNextException()` branch as untested.
- The old #151 shortened main's FR-2.5 test description and listed #149 instead of #151 on
  FR-4.3. Both were restored from main during the sync.

## Human review

- Reviewed by: Rudra (driver); Pranav reviews #151 and the notes PR
- PRs: [#151](https://github.com/pranavg18/ledger-wallet-api/pull/151) and the PR adding this note

## Follow-ups

- Add a unit test for `PostgresConcurrencyFailureClassifier` where the SQLSTATE is only on
  `getNextException()`.
- Stage 3 review bullets on [#87](https://github.com/pranavg18/ledger-wallet-api/pull/87), then
  T3.16 (live `simulate-transfer`).
