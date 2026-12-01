---
type: review
created: 2026-12-01
author: TanujShah18
tags: [review, stage-4]
requirements: [SK-8, TQ-7, TQ-8]
---

# Stage 4 review

**TL;DR.** This draft records the evidence for the [v1.0.0 release](https://github.com/pranavg18/ledger-wallet-api/issues/111).
The rehearsal and current-main checkpoint establish the starting point. The final review
will record the exact candidate used for the demo and release checks.

## What worked

- The agreed API description is checked against the running application in CI. The
  [full OpenAPI gate](https://github.com/pranavg18/ledger-wallet-api/pull/148) compares every
  public operation and validates the captured reconciliation rejection against the generated schema.
- The [Bruno rehearsals](../../docs/demo.md#bruno-transfer-and-reversal-rehearsal) use checked-in
  requests for the original transfer, replay, parallel attempts and reversal. The documented
  results give presenters a concrete expected outcome for each step.
- The [Windows checkpoint](../../docs/demo.md#windows-local-check-rehearsal) passed build,
  Maven verification, startup and health on main at `2db7e2e`. All 400 tests passed, the
  listener stopped, and the full OpenAPI comparison passed from that build.

## What did not work

- A test could finish reading an HTTP response before the server emitted its log line. The
  [D-4 fix](https://github.com/pranavg18/ledger-wallet-api/pull/156) gives the assertions a
  bounded wait and preserves the original checks.
- The current-main [traceability checkpoint](../../docs/traceability.md#stage-4-traceability-audit)
  still found rows with planned verification or missing pull-request links. The final audit
  will check those rows against the landed candidate.

## What we will change

- Record one candidate SHA for the demo, live skill runs, final matrix audit and CI record.
- Add the team's review observations after the demo, linking each result to its issue, test
  or observed run.

## Evidence for the final candidate

| Evidence | Record |
|---|---|
| Candidate SHA and CI | [CI results log](../../docs/testing.md#ci-results-log) |
| Bruno walkthrough and live skills | [Presenter sequence](../../docs/demo.md), [#109](https://github.com/pranavg18/ledger-wallet-api/issues/109) and [#114](https://github.com/pranavg18/ledger-wallet-api/issues/114) |
| Knowledge share | [Quality and release evidence](../../docs/stage-4-quality-knowledge-share.md), [[stage-4-knowledge-share-aprajita]], [[stage-4-knowledge-share-pranav]], [[stage-4-knowledge-share-rudra]] |
| Final traceability and release | [Matrix audit](../../docs/traceability.md#stage-4-traceability-audit) and [#111](https://github.com/pranavg18/ledger-wallet-api/issues/111) |

Before publishing, confirm the candidate checks, approve the release PR, update the
[changelog](../../CHANGELOG.md) and Maven version, then tag the merged release commit and
publish the matching GitHub release.
