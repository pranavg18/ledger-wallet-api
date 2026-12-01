---
type: ai-session
created: 2026-12-01
author: claude-code
tags: [ai-session, stage-4, demo, bruno]
requirements: [FR-2.3, FR-3.1, FR-3.4, FR-4.3, NFR-SEC-3]
---

# AI session: Rudra's Stage 4 preparation

**Tool / model:** Claude Code (Opus 5.5)
**Driver:** @rudra-shroff06
**Goal:** Prepare the Stage 4 knowledge share and demo segment, make the Bruno collection able to
run that segment, close the classifier test gap from Stage 3, and write two Stage 4 notes.
[Issue #64](https://github.com/pranavg18/ledger-wallet-api/issues/64),
[Issue #109](https://github.com/pranavg18/ledger-wallet-api/issues/109)

## What was done

- [[stage-4-knowledge-share-rudra]] ([#162](https://github.com/pranavg18/ledger-wallet-api/pull/162)):
  five pieces, the transfer flow, ten questions, the demo steps and the `simulate-transfer` plan.
  A script checked every class and test name against `main`.
- Bruno fix ([#163](https://github.com/pranavg18/ledger-wallet-api/pull/163)): `Replay transfer`,
  `Concurrent transfer` and `Reverse transaction again`, `Reverse transaction` pointed at the
  transfer, and wallet IDs set automatically. Bruno CLI 4.4.0 passed the whole segment with the
  walkthrough's balances.
- A `PostgresConcurrencyFailureClassifierTest` for SQLSTATEs reported only on
  `getNextException()`, the gap recorded in [[sqlstate-retry-classification]].
- [[bruno-collections-as-demo-scripts]] and [[secrets-on-the-command-line]].

## What worked

- Writing the demo steps against the real request files is what exposed the broken collection,
  before anyone tried it live.
- Mutation checks: removing the `getNextException()` loop makes exactly the two new tests fail
  while the old retry test still passes, which proves the gap was real.

## What failed / needed correction

- Passing `adminToken` with `--env-var` through `npx` put the token into npm's command echo in the
  local run logs. The logs were deleted, the token was a throwaway, and the README and a note now
  say not to do it.
- The first ID-extraction script used Git Bash paths inside Windows Python code strings and
  couldn't open the files. Passing the paths as arguments fixed it.
- The knowledge-share draft said the controller adds `Idempotent-Replayed`. It's
  `MoneyMovementResponse`, and the note was corrected before the PR.

## Human review

- Reviewed by: Rudra (driver); Pranav approved #162, and #163 is with Pranav and Aprajita
- PRs: #162, #163, the classifier-test PR and the PR adding this note

## Follow-ups

- Rehearse the demo segment in the Bruno app on the release candidate (T4.1).
- Run `simulate-transfer` live after the Bruno segment (T4.2).
