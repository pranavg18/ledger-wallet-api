---
type: ai-session
created: 2026-11-30
author: claude-code
tags: [ai-session, stage-3, reconciliation, hash-chain, security]
requirements: [FR-4.6, FR-5, FR-5.1, FR-5.5, FR-5.6, NFR-PERF-2, NFR-SEC-3, NFR-MNT-1, FR-2.6]
---

# AI session: Pranav's Stage 3 integrity, reconciliation and key-check work

**Tool / model:** Claude Code (Claude Opus 5.5)
**Driver:** Pranav Goyal
**Goal:** Implement T3.4 (the hash chain and the HMAC key check) and T3.10 (reconciliation), add
the T3.3 idempotency drift test, and review the teammates' Stage 3 PRs in the review ring.
Issues [#49](https://github.com/pranavg18/ledger-wallet-api/issues/49),
[#55](https://github.com/pranavg18/ledger-wallet-api/issues/55),
[#48](https://github.com/pranavg18/ledger-wallet-api/issues/48)

## What was done

- **Hash chain and key (FR-4.6, ADR-0008):**
  - the chain walk ([#93](https://github.com/pranavg18/ledger-wallet-api/pull/93));
  - the `LEDGER_HMAC_KEY` wiring with a fixed dev key
    ([#95](https://github.com/pranavg18/ledger-wallet-api/pull/95));
  - the key check against `ledger_metadata`
    ([#99](https://github.com/pranavg18/ledger-wallet-api/pull/99));
  - running that check at startup
    ([#128](https://github.com/pranavg18/ledger-wallet-api/pull/128)).
- **Reconciliation (FR-5):**
  - the queries ([#97](https://github.com/pranavg18/ledger-wallet-api/pull/97));
  - the one-snapshot service and the NFR-PERF-2 tests
    ([#100](https://github.com/pranavg18/ledger-wallet-api/pull/100));
  - `GET /api/v1/admin/reconciliation`
    ([#115](https://github.com/pranavg18/ledger-wallet-api/pull/115));
  - the user guide, the Bruno requests and a tested tamper-detection walkthrough
    ([#129](https://github.com/pranavg18/ledger-wallet-api/pull/129)).
- **Idempotency (FR-2.6):** a drift test that ties `IdempotencyService.isStored` to the HTTP
  catalogue ([#123](https://github.com/pranavg18/ledger-wallet-api/pull/123)).
- **Reviews in the ring:**
  - Rudra's #104, #107, #121, #122 and #80;
  - Tanuj's #117 and #119;
  - a compatibility check of Aprajita's #101.
- **Brain notes:** [[jdbc-fetch-size-streaming]] and [[spring-startup-checks-before-traffic]].

## What worked

- **Writing the NFR-PERF-2 test before tuning anything.** It found a design defect: one chain
  query per wallet took 19.6 s for 100,000 entries over 50,001 wallets. Timing each phase showed
  the cause was 50,001 round trips, not the aggregates. One streamed `(wallet_id, seq)` query
  brought it to 0.59 s ([[jdbc-fetch-size-streaming]]).
- **Mutation checks on every test that matters.** For each one we broke the code on purpose and
  watched the test fail: REPEATABLE READ swapped for READ COMMITTED, the wallet-change restart
  removed, the ordering dropped, the startup check skipped, the chain walk removed from
  reconciliation.
- **Proving documentation with a test.** `ReconciliationTamperDetectionIT` runs the guide's tamper
  walkthrough over HTTP, so the expected output in the guide can't drift from the real report.
- **Test merges before approving.** Merging a teammate's branch with current `main` locally caught
  what CI on that branch couldn't see, such as #77's `ArchitectureTest` and the `LedgerCounts`
  conflict between #117 and #101.

## What failed / needed correction

- **The first `HmacKeyWiringIT`** could print the key when it failed. Tanuj caught it, and it now
  compares a boolean with "(values not shown)".
- **The first reconciliation queries** reported a transaction twice when it was unbalanced in two
  currencies. Tanuj caught it, and it's fixed with `DISTINCT ON`.
- **The first key check had a race:** a second instance could save the key check and post the
  first entry between this instance's read and its entries check, so the right key was refused.
  Tanuj reproduced it (#105), and the verifier now reads the row again. It's logged as defect D-1.
- **The layering fix for #115 reached GitHub after #115 had merged,** so `main` briefly had `api`
  depending on a `repository` type. Tanuj fixed it in #117 (D-2). Lesson: push every fix before a
  PR is approved, and run new gates such as `ArchitectureTest` locally first.
- **Assumptions corrected on reading the code:**
  - the JIT warm-up was not the cause of the slow runs;
  - the `Clock` bean comes in #101, not #98.
- **The gitleaks allowlist entry #49 asks for** was blocked by the permission check, as a change to
  a security control. It's left to Pranav and the team.
- **Not verified:** the Bruno requests in #129 couldn't be run, because no Bruno CLI was installed.

## Human review

- Reviewed by: Pranav (driver), and Tanuj (ring reviewer) on each PR below. #128 and #129 were
  still waiting for his review when this note was written.
- PRs: [#93](https://github.com/pranavg18/ledger-wallet-api/pull/93),
  [#95](https://github.com/pranavg18/ledger-wallet-api/pull/95),
  [#97](https://github.com/pranavg18/ledger-wallet-api/pull/97),
  [#99](https://github.com/pranavg18/ledger-wallet-api/pull/99),
  [#100](https://github.com/pranavg18/ledger-wallet-api/pull/100),
  [#115](https://github.com/pranavg18/ledger-wallet-api/pull/115),
  [#123](https://github.com/pranavg18/ledger-wallet-api/pull/123),
  [#128](https://github.com/pranavg18/ledger-wallet-api/pull/128),
  [#129](https://github.com/pranavg18/ledger-wallet-api/pull/129)

## Follow-ups

- Switch `checkedAt` and the key check's timestamp to Aprajita's `Clock` bean once #101 merges.
- FR-5.1: a reconciliation run during live transfers, once the transfer endpoint (#121) merges.
- T3.13 security and negative tests (#58), once the business endpoints are on `main`.
- Decide on the gitleaks allowlist entry for the dev key (#49).
- Run the reconciliation Bruno requests in the next rehearsal.
