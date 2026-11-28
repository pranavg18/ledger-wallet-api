---
type: research
created: 2026-11-28
author: codex
tags: [stage-2, docker-compose, local-check]
requirements: [SK-4, NFR-PORT-1, TQ-5]
sources: [https://docs.docker.com/reference/cli/docker/compose/up/, https://docs.docker.com/reference/cli/docker/compose/down/]
---

# Docker Compose lifecycle in local-check

**TL;DR.** The local check starts an API process for its health probe and uses the developer's
Compose database. These resources have different lifetimes. The script stops the API it started,
and the developer decides when to stop the database.

## Key ideas

- `docker compose up -d --wait` starts services in the background and waits until they are
  running or healthy. A service with a health check can report readiness before the API starts.
- Compose can reuse an already running project service. Running `up` gives the script no basis
  for deciding that the service is safe to stop on exit.
- `docker compose down` stops and removes the project's service containers and networks.
  Adding `--volumes` also removes declared named volumes and attached anonymous volumes.
  A named local ledger volume can therefore survive a normal stop and start.

## Related

- [[testcontainers-isolated-postgresql-tests]]
- [[engineering-process]]

## Implications for our project

- [Pranav's macOS run in PR #71](https://github.com/pranavg18/ledger-wallet-api/pull/71) passed
  all four steps. The API exited and PostgreSQL stayed running on port 5432. Record both
  observations when collecting the other laptop runs (SK-4, NFR-PORT-1).
- Keep the test suite on disposable Testcontainers PostgreSQL (TQ-5) and the API health
  run on the local Compose service. Document `docker compose down` as an explicit developer
  action so a repeated check leaves a database already in use available.
- **Takeaway selected by TanujShah18.** After `local-check` exits, I’d verify that the API it
  started has stopped and PostgreSQL is still running. That tells me the script cleaned up its
  own process without interrupting anyone already using the local database.
