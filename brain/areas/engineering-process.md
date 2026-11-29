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
- [[openapi-3-springdoc-contract]]: the API contract and how drift is detected (NFR-DOC-1)

## Stage 2 research

- [[openapi-problem-examples-and-validation]]
- [[local-check-compose-lifecycle]]

## Stages

- Stage 2 (design) is current; its tasks are T2.1 to T2.17 in `IMPLEMENTATION_PLAN.md`.
- Stage 1 (archived): [[stage-1-requirements]] and [[stage-1-review]]

## AI sessions

- [[ai-session-2026-11-28-adr-0008]] (Stage 2)

Archived with Stage 1:

- [[ai-session-2026-11-08-stage-1-skeleton]]
- [[ai-session-2026-11-09-srs-review]]
- [[ai-session-2026-11-27-stage-1-research-notes]]
- [[ai-session-2026-11-28-stage-1-research-notes]]
- [[ai-session-2026-11-28-rudra-stage-1-research]]
