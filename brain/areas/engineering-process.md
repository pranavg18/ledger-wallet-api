---
type: moc
created: 2026-11-08
author: claude-code
tags: [moc, process]
requirements: [SK-1, SK-2, SK-3, SK-4, SK-5, TQ-5, NFR-SEC-3, NFR-DOC-1]
---

# Engineering process

This is an ongoing area: how the team builds, tests, documents and uses AI.

## Knowledge and AI tooling

- [[para-second-brain]]: how this vault is organised, and the ingest → refine → query loop
- [[agent-skills-format]]: SKILL.md rules, and how our five skills are validated

## Build, test and CI

- [[stage-3-review]]: Stage 3 review and release evidence
- [[github-actions-maven-gitleaks]]: the CI jobs, Maven verify and secret scanning (NFR-SEC-3)
- [[testcontainers-isolated-postgresql-tests]]: throwaway PostgreSQL for integration tests (TQ-5)
- [[testing-concurrency-in-java]]: how concurrency tests make requests really collide (TQ-4)
- [[postgresql-fault-injection-with-triggers]]: making PostgreSQL raise a chosen SQLSTATE in tests (TQ-2)
- [[openapi-3-springdoc-contract]]: the API contract and how drift is detected (NFR-DOC-1)
- [[openapi-problem-examples-and-validation]]: checking problem examples (NFR-DOC-1)
- [[local-check-compose-lifecycle]]: what local-check stops and leaves running (SK-4)
- [[bruno-collections-as-demo-scripts]]: chaining Bruno requests with runtime variables, and the CLI
- [[secrets-on-the-command-line]]: why tokens go in environment files, not arguments (NFR-SEC-3)

## Stages

- Stage 3 (implementation, testing and CI) is current; its tasks are T3.1 to T3.19 in `IMPLEMENTATION_PLAN.md`.
- Stage 2 release closeout is in progress: [review and release checklist PR #76](https://github.com/pranavg18/ledger-wallet-api/pull/76); the four team contributions are present, with local-check evidence and release checks remaining.
- Stage 2 (design) notes stay in `projects/` until `v0.2.0` is tagged.
- Stage 4 preparation (T4.4): [[stage-4-knowledge-share-pranav]], [[stage-4-knowledge-share-rudra]],
  [[stage-4-knowledge-share-aprajita]] (also the FR-1 walkthrough, T4.3)
- Stage 1 (archived): [[stage-1-requirements]] and [[stage-1-review]]

## AI sessions

Stage 3:

- [[ai-session-2026-11-29-rudra-t3-2-idempotency]]
- [[ai-session-2026-11-29-rudra-t3-8-t3-9]]
- [[ai-session-2026-11-30-pranav-stage-3-integrity]]
- [[ai-session-2026-11-30-aprajita-stage-3-ledger]]
- [[ai-session-2026-11-30-rudra-notes-audit]]
- [[ai-session-2026-11-30-rudra-t3-12-concurrency-rollback]]
- [[ai-session-2026-12-01-rudra-stage-3-notes]]
- [[ai-session-2026-12-01-rudra-t3-16-simulate-transfer]]
- [[ai-session-2026-12-01-rudra-stage-4-prep]]

Stage 2:

- [[ai-session-2026-11-28-adr-0008]]
- [[ai-session-2026-11-28-adr-0010-0011]]
- [[ai-session-2026-11-28-architecture-components]]
- [[ai-session-2026-11-28-rudra-stage-2-design]]
- [[ai-session-2026-11-29-idempotency-review-fix]]
- [[ai-session-2026-11-29-pranav-interface-freeze]]
- [[ai-session-2026-11-29-pranav-stage-2-notes]]
Archived with Stage 1:

- [[ai-session-2026-11-08-stage-1-skeleton]]
- [[ai-session-2026-11-09-srs-review]]
- [[ai-session-2026-11-27-stage-1-research-notes]]
- [[ai-session-2026-11-28-stage-1-research-notes]]
- [[ai-session-2026-11-28-rudra-stage-1-research]]
