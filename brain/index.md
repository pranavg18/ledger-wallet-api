---
type: index
created: 2026-11-08
author: claude-code
tags: [index]
---

# Ledger Wallet API: second brain

This is the entry point to the team's knowledge base. Open the `brain/` folder as a vault in
Obsidian. Rules for writing notes: `_schema.md`. Every skill run is recorded in [[log]].

## Now

- Stage 3 (implementation, testing and CI): tasks T3.1 to T3.19 in `IMPLEMENTATION_PLAN.md`; Rudra's T3.2, T3.8 and T3.9 implementations are merged, and T3.12 is in progress in [#151](https://github.com/pranavg18/ledger-wallet-api/pull/151).
- Stage 2 (design): its AI sessions are listed in [[engineering-process]] until `v0.2.0`.
- Stage 2 release closeout remains open: the review and release checklist is in [PR #76](https://github.com/pranavg18/ledger-wallet-api/pull/76). Its four team contributions are present; local-check evidence and release checks remain.
- Stage 1 is released (`v0.1.0`) and archived: [[stage-1-requirements]], [[stage-1-review]]

## Current AI sessions

- [[ai-session-2026-11-29-rudra-t3-2-idempotency]]
- [[ai-session-2026-11-29-rudra-t3-8-t3-9]]
- [[ai-session-2026-11-30-rudra-notes-audit]]
- [[ai-session-2026-11-30-rudra-t3-12-concurrency-rollback]]

## Areas

- [[ledger-domain]]: accounting rules, idempotency, concurrency, integrity
- [[engineering-process]]: second brain, skills, CI, AI sessions

## Resources

- [[double-entry-bookkeeping]]
- [[money-as-integer-minor-units]]
- [[idempotency-keys]]
- [[postgresql-concurrency-control]]
- [[postgresql-advisory-locks]]
- [[postgresql-savepoints]]
- [[spring-transaction-management]]
- [[agent-skills-format]]
- [[para-second-brain]]
- [[reversals-refunds-adjustments]]
- [[uuid-v4-v7-sequential-ids]]
- [[testing-concurrency-in-java]]
- [[flyway-migrations-append-only-triggers]]
- [[tamper-evident-logs-hash-chains]]
- [[ledger-reconciliation-strategies]]
- [[jakarta-bean-validation-request-input]]
- [[rfc-9457-problem-details]]
- [[admin-endpoint-protection]]
- [[github-actions-maven-gitleaks]]
- [[testcontainers-isolated-postgresql-tests]]
- [[openapi-3-springdoc-contract]]
- [[openapi-problem-examples-and-validation]]
- [[local-check-compose-lifecycle]]
- [[postgresql-advisory-locks]]
- [[postgresql-savepoints]]
- [[hmac-sha256-in-java-jca]]
- [[jackson-3-strict-request-parsing]]
- [[jdbc-fetch-size-streaming]]
- [[spring-startup-checks-before-traffic]]

## Outside the vault

- [[stage-4-review]]: demo verification, final traceability, and release evidence
- Requirements: `docs/srs.md`
- Decisions: `docs/adr/`
- Traceability: `docs/traceability.md`
