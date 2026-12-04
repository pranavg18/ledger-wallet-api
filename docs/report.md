---
title: "Ledger Wallet API: Project Report"
subtitle: "Project 2, Financial Ledger and Digital Wallet API"
date: "4 December 2026"
---

## 1. Cover and summary

| | |
|:--|:----------|
| **Team** | Team TRAP |
| **Members** | Pranav Goyal (`pranavg18`), Aprajita Agarwal (`apps05`), Rudra Hardik Shroff (`rudra-shroff06`), Tanuj Hardikkumar Shah (`TanujShah18`) |
| **Repository** | <https://github.com/pranavg18/ledger-wallet-api> |
| **Final release** | `v1.0.0` (tag on `8f77f8e`, the same code as candidate `889de6e`) |
| **Stack** | Java 21, Spring Boot 4.1, PostgreSQL 17, Flyway, JUnit 5, Testcontainers, GitHub Actions |

**Problem statement.** In a badly designed wallet backend, two simultaneous balance updates can
overwrite each other, and one network retry can charge a customer twice. The brief asks for a
backend that treats money as a verifiable fact instead of a number that can be overwritten. That
means a REST API for wallets and transfers, backed by a tamper-evident double-entry ledger, built
around ACID transactions, data integrity, idempotency and clean API design.

**What we built.** Ledger Wallet API is a Spring Boot REST service over PostgreSQL:

- Every movement of money is one database transaction whose ledger entries sum to zero.
- Ledger tables are append-only, and the database rejects updates and deletes.
- Each entry carries an HMAC that chains it to the wallet's previous entry.
- Money-moving requests need an `Idempotency-Key`.
- Concurrent requests lock wallets in one fixed order.
- An admin endpoint reconciles the whole ledger.

All five functional requirements and their 35 detailed requirements are implemented. 400
automated tests pass in CI. All 109 SRS requirement IDs are traced to an issue, a PR and
evidence in `docs/traceability.md`. The team shipped four releases (`v0.1.0` to `v1.0.0`), five
Agent Skills and a second brain of 65 notes.

## 2. Scope and FR status

**In scope** (`docs/srs.md` v1.4):

- users and one wallet per user per currency (INR, USD and EUR);
- simulated deposits, idempotent transfers, admin-only reversals and admin reconciliation;
- a health check, a hand-written OpenAPI contract and a Bruno request collection (`api-client/`).

**Out of scope:**

- any client UI;
- end-user authentication (TBD-1: clients are trusted, and admin routes use a static token);
- real bank integration;
- currency exchange;
- HMAC key rotation;
- a hosted deployment. Release 1.0 runs as one JAR with Compose PostgreSQL on a laptop (ADR-0013).

| FR | Requirement | Status | How it is met | Main evidence |
|:----|:-------|:---|:---------------|:----------|
| FR-1 (7 sub-reqs) | Users and currency wallets; every balance backed by ledger entries | **Done** | Wallets start at 0, and no endpoint sets a balance. A deposit debits a per-currency system funding account and credits the wallet. Statements use cursor pagination. | `UsersAndWalletsE2eIT`, `DepositsE2eIT`, `TransactionsE2eIT`, `JdbcRepositoriesIT` |
| FR-2 (10) | Transfers that require an `Idempotency-Key` | **Done** | The key is stored with a SHA-256 fingerprint of method, path and canonical JSON body. The same key and body replays the stored response. A different body gets 422, and a request still in flight gets 409. The key record commits in the same transaction as the entries. | `TransferEndpointIT`, `DefaultIdempotencyServiceTest`, `IdempotencyKeyInterceptorIT`, `RequestFingerprintTest` |
| FR-3 (5) | Concurrent transfers on one wallet without races | **Done** | All wallets involved are locked in one `SELECT … ORDER BY id FOR UPDATE`. Serialisation failures and deadlocks are retried up to 3 times, then 503. Disjoint transfers don't block each other. | `ConcurrencyIT`, `DepositRetryE2eIT`, `DefaultRetryOnConcurrencyFailureTest` |
| FR-4 (7) | Immutable audit trail; corrections as reversals | **Done** | Triggers reject `UPDATE`, `DELETE` and `TRUNCATE` on ledger tables. Reversals mirror the original entries, at most once. Each wallet has an HMAC-SHA-256 hash chain, and the app checks the key at startup. | `LedgerImmutabilityIT`, `ReversalEndpointIT`, `HmacKeyCheckIT`, `HmacSha256EntryHasherTest` |
| FR-5 (6) | Admin reconciliation | **Done** | One read-only snapshot checks four things: zero sums per currency and per transaction, cached balance against the entries' sum, and every hash chain. The report lists typed discrepancies with expected and actual values. | `ReconciliationEndpointIT`, `ReconciliationTamperDetectionIT`, `LedgerIntegrityIT`, `ReconciliationPerformance*IT` |

No FR is partial or not done. Two documented limits remain inside "done", and both are covered in
section 10:

- the hash chain cannot detect deletion of a wallet's newest entries;
- the database owner role can switch the triggers off. The chain then detects the edit, but cannot
  prevent it.

The live Bruno demonstration of the FRs takes place at the viva.

## 3. Architecture and key design decisions

The code has four layers: `api` → `service` → `domain` and `repository`.

- **`api`** holds controllers, DTOs and error mapping, with no business logic.
- **`service`** owns every database transaction.
- **`domain`** is pure Java: `Money`, entries, the balancing rule and the HMAC message format.
  It has no Spring or SQL.
- **`repository`** holds provider interfaces and their `JdbcClient` implementations, and is the
  only layer with SQL.

`ArchitectureTest` fails the build if a layer depends on one it shouldn't.

A money-moving request passes through these steps in order:

1. `AdminTokenFilter`, for admin routes only.
2. `IdempotencyKeyInterceptor`, which checks the header before the body is read.
3. The controller.
4. `RetryOnConcurrencyFailure`.
5. `IdempotencyService`. It opens a READ COMMITTED transaction, takes an advisory lock on the
   key, and runs the action inside a savepoint.
6. The deposit, transfer or reversal service, which builds a `PostingCommand`.
7. `LedgerPostingService`. It locks every wallet in one ordered statement and rechecks funds
   under the lock. It then assigns each entry's sequence number, computes the HMAC, inserts the
   entries and updates the cached balances.

All of this commits or rolls back together. `docs/architecture.md` has seven diagrams: component,
deployment, ER, class, and three sequence diagrams.

| ADR | Decision | Why |
|:--|:-----------|:-----------|
| 0002, 0003 | Java 21 + Spring Boot + Maven; PostgreSQL (not SQLite), Flyway, Testcontainers | FR-3 needs real row-level locking. Tests must run against the same database as production. |
| 0004 | Money as `long` minor units; no floating point anywhere | Exact arithmetic. Every amount is a positive integer that is checked at the boundary. |
| 0005 | Signed entries from the holder's view (negative = debit); cached balance per wallet | Balancing is just "entries sum to zero". Balance reads don't scan the ledger (NFR-PERF-3). |
| 0006 | READ COMMITTED; all wallet locks in one `ORDER BY id FOR UPDATE`; retry `40001` and `40P01` from outside the transaction | One global lock order means no deadlock cycles, whatever direction transfers go. |
| 0007 | One global key space; fingerprint of method, path and canonical body; advisory lock for in-flight keys; responses stored, then purged after 24 h | Replays return byte-identical responses, and a concurrent duplicate gets 409 instead of posting twice. |
| 0008 | Append-only triggers (`ENABLE ALWAYS`); separate owner and app database roles; per-wallet HMAC chain with the key kept outside the database | The database itself refuses edits. Anyone with database access alone can't rebuild a valid chain. |
| 0009 | `JdbcClient`, not JPA | Locks, advisory locks and aggregates are plain SQL anyway. Bound parameters only. |
| 0010 | RFC 9457 problem details and a catalogue of 22 published error codes | Clients branch on one stable `code`, and stack traces are never shown. |
| 0011 | Static `X-Admin-Token` filter, compared in constant time | Release 1.0 has no end-user authentication (TBD-1), so admin routes get one token. A wrong method with no token gives 401, so routes aren't revealed. |
| 0012 | Hand-written OpenAPI is the contract; a CI gate compares it with springdoc's runtime description | Drift between the docs and the code fails the build. |
| 0013 | Release 1.0 is one JAR, Compose PostgreSQL 17 and Bruno on one laptop | It matches the course demo and closes TBD-3. |

Every ADR cites at least one brain note, and CI checks that the link resolves.

## 4. Testing and quality of AI-generated code

**Test suite.** The v1.0.0 candidate run ([Actions run 46651720197][ci]) passed **216 unit tests
and 184 integration tests**:

- 39 unit test classes;
- 36 integration classes, 6 of them HTTP end-to-end.

Integration tests run against a throwaway `postgres:17-alpine` container started by
Testcontainers, never a developer's database (TQ-5). The container uses the real owner and app
roles, so the immutability triggers apply in tests too. Each test's Javadoc names
the requirement IDs it covers. Some notable tests:

- **`ConcurrencyIT`**: no negative balance under concurrent debits, disjoint wallets not blocking
  each other, and rollback after a mid-transfer failure. Opposite-direction transfers are covered
  by `PostingEngineIT`.
- **`LedgerIntegrityIT`**: 400 seeded random deposits, transfers and reversals, checked against a
  model.
- **`ReconciliationTamperDetectionIT`**: an edited entry shows up as `HASH_CHAIN_BROKEN` over HTTP.
- **Two 100,000-entry reconciliation tests** (NFR-PERF-2): the median is 0.52 s with 1,001 wallets
  and 0.59 s with 50,001 wallets, against a 5 s limit.
- **Transfer p95 benchmark** (NFR-PERF-1): with 20 concurrent clients, p95 was 34.5 ms and
  69.6 ms in two runs, against a 200 ms limit.

**CI gates.** Branch protection on `main` requires all three CI jobs and one approving review from
a non-author.

- **`build-and-test`** runs Spotless and `./mvnw verify`. That covers:
  - all tests;
  - `ArchitectureTest`;
  - a JaCoCo gate of at least 80% line coverage for every `domain` and `service` package;
  - the OpenAPI drift gate.
- **`secret-scan`** runs gitleaks over the full history.
- **`validate-docs`** runs the skill and brain validators and their unit tests.

**Quality of AI-generated code.** Most of the code was written with AI assistance (Claude Code
or Codex), so we treated AI output as untrusted until a human and the gates had checked it:

1. **Rules up front.** `AGENTS.md` gives every agent the domain rules: no floats, balanced
   transactions, append-only ledger, one transaction per operation, idempotency, ordered locks.
2. **Human review.** Every PR was reviewed by someone who didn't write it. Reviewers asked for
   changes 19 times.
3. **Tests that can fail.** For the important tests, we broke the code on purpose and watched the
   test fail. For example, we swapped REPEATABLE READ for READ COMMITTED, removed the chain walk,
   and chained every entry from genesis.
4. **Defect log** (`docs/testing.md` §5). Five defects were found, each with a regression test.
   - Four were caught by automated gates. `ArchitectureTest` caught two layering violations (D-2,
     D-3), and CI caught a test that depended on shared database state (D-5) and a
     timing-dependent log assertion (D-4).
   - One was caught by human review: a startup race (D-1, section 6).
5. **Comprehension.** Each member wrote a knowledge-share note (Tanuj's is
   `docs/stage-4-quality-knowledge-share.md`), so that anyone can explain any merged code at the
   viva.

The typical AI defects were plausible but wrong:

- layering shortcuts;
- a missed interleaving in a race;
- tests that leaked a secret on failure;
- documentation claiming more than had been observed.

Each one looked fine at a glance. They were found by a gate written for that class of mistake, by
a CI run, or by a reviewer reading the code.

## 5. Agent skills and second brain usage

All five skills follow the agentskills.io format, cite a brain note, and are checked in CI by
`scripts/validate_skills.py`. Each was evaluated against written prompts (`docs/testing.md` §4).

| Skill | Owner | What it does | How we used it |
|:----|:--|:--------|:------------|
| `brain-ingest` | Tanuj | Turns one source into a short, linked research note in `brain/inbox/` | 30 logged runs; most research notes came in through it. The Stage 1 evaluation passed all 3 prompts, including reporting that a paywalled source couldn't be read instead of writing a note. |
| `brain-refine` | Aprajita | Files inbox notes into PARA folders, merges duplicates, fixes links, and spot-checks AI-written notes | 6 runs. Stage 2 checked the 7 AI-written seed notes against their sources. The final run filed the last 7 inbox notes (#173). |
| `brain-query` | Pranav | Answers or drafts from the brain with citations, and traces a requirement from note to ADR, code and test | 8 runs. It drafted ADR-0008, ADR-0010 and ADR-0011 from the notes, and traced FR-2 (6 gaps in Stage 3). The FR-5 trace found 5 tests missing from the matrix, fixed in #172. |
| `local-check` | Tanuj | Builds, runs all tests, starts the API on local PostgreSQL, checks health, and stops it | It passed on all four laptops, macOS and Windows (T2.14), and again on Windows in Stage 3. |
| `simulate-transfer` | Rudra | Runs the full workflow: two wallets, deposit, idempotent transfer and replay, two concurrent transfers, then reconciliation | All 12 checks passed against the real API (T3.16). Running it twice on the same ledger was safe. Its failure-mode fixes have regression tests in `scripts/tests/`. |

**Second brain.** `brain/` is an Obsidian vault organised by PARA, with rules in
`brain/_schema.md`. It holds:

- 34 research notes in `resources/`;
- 22 project notes in `projects/`: stage reviews, knowledge shares and AI-session notes;
- 7 archived Stage 1 notes;
- 2 area maps of content.

CI checks every note's frontmatter, every wikilink, and that each ADR cites a note. We used it in
four ways:

1. **Research before design.** In Stage 1, each member added three research notes on their area
   (T1.2), covering topics such as idempotency, locking, hash chains and money representation.
2. **Decisions cite research.** ADRs and skills link the notes they rest on. `brain-query` drafts
   from those notes and marks claims that no note supports.
3. **Memory of what went wrong.** Each stage review collects "what worked / what did not / what we
   will change" bullets from every member. 21 AI-session notes record each AI session's goal,
   result and corrections.
4. **Audit trail.** `brain/log.md` has 68 dated entries, covering every skill run and AI session.

## 6. AI-assisted development

**Who decided what.** AI tools wrote most of the code and drafted many documents, including
several ADRs. The design decisions were made by the team.

- Each ADR names its human deciders: the area owner, or the whole team for ADR-0001 to ADR-0004
  and ADR-0013.
- Every ADR went through PR review, where its decisions were kept or changed.
- The choices that shape the system came from us and were checked against the SRS: PostgreSQL
  over SQLite, READ COMMITTED with one ordered lock, advisory locks for idempotency, append-only
  triggers with an HMAC chain, and the error model.

Where an AI draft got a decision wrong, a team member overruled it. Examples are below, and under
Disagreements in section 7.

We used Claude Code (Opus 5.5) and Codex. 21 AI-session notes record what each session did, what
worked and what needed correcting.

**Where it helped:**

- **Stage 1 setup.** One session generated the Maven project and wrapper, `AGENTS.md`, the CI
  workflow, both validators, ADR-0001 to ADR-0004, the brain vault with 7 seed notes, and drafts of
  all five `SKILL.md` files. `./mvnw verify` passed locally before CI existed.
- **Requirements review.** AI cross-checked three LLM reviews of the SRS against the brief and the
  IETF draft, which settled the points where the reviewers disagreed.
- **Test-first performance work.** The NFR-PERF-2 test exposed a design defect: one chain query
  per wallet took 19.6 s for 50,001 wallets. Timing each phase traced it to round trips, and one
  streamed query brought it down to 0.59 s.
- **Volume.** It wrote much of the 11,000 lines of test code and the mutation checks, and ran
  local merges of teammates' branches that caught conflicts before CI did.

**Where it went wrong:**

- **Going beyond the SRS or the contract.**
  - The first ADR-0008 draft invented discrepancy types, then dropped FR-5.6's expected and actual
    values.
  - Research notes added rules the SRS doesn't have, such as a 32-byte key minimum.
  - #133 claimed more about gitleaks than one test showed.
- **Layering.** ADR-0010's first draft made `service` depend on `api`. The same kind of mistake
  later reached code as D-2 and D-3.
- **Secrets.** The first `HmacKeyWiringIT` printed the key when it failed. An `npx --env-var` call
  echoed a throwaway admin token into local logs.
- **Unverified knowledge.** The Stage 1 seed notes were written from the model's general knowledge,
  and their sources were only checked to resolve. `brain-refine` (T2.4) had to verify them
  against the sources.

**An instance of human need: the startup race (D-1, #105).** The AI-written `HmacKeyVerifier`
stores a key-check value on a new ledger, and refuses to start if the ledger has entries but no
check. Its tests passed. Tanuj, reviewing #99, asked what happens when two instances start at
once:

1. Instance A reads no key check.
2. Instance B stores the same check and posts the first entry.
3. A sees entries, concludes the check is missing, and refuses the correct key.

The tests written in the same session didn't cover that interleaving. Tanuj reproduced it. The
fix makes A read the check again before refusing, with a regression test
(`HmacKeyCheckStartupRaceIT`), and it landed before #99 merged.

A second instance was a requirements judgement. ADR-0007's draft added a `UNIQUE` constraint on
the transaction's idempotency key. Pranav pointed out that after the 24-hour purge (FR-2.7), a key
may legitimately post again, so the constraint would have turned a valid request into a 500.

## 7. Team process

| Member | Role | Areas owned (`IMPLEMENTATION_PLAN.md`) |
|:-----|:-----|:-----------------|
| Aprajita Agarwal | R1, ledger core | ADR-0005 and ADR-0009, schema migration and triggers, posting engine, users, wallets and deposits, integrity tests, `brain-refine` |
| Rudra Hardik Shroff | R2, money movement | ADR-0006 and ADR-0007, sequence diagrams, idempotency service, transfers, reversals, concurrency and rollback suites, `simulate-transfer` |
| Pranav Goyal | R3, integrity and API safety | Repo setup and SRS draft, ADR-0008, ADR-0010 and ADR-0011, architecture doc, error model and validation, hash chain, reconciliation, security tests, `brain-query` |
| Tanuj Hardikkumar Shah | R4, quality, CI and docs | ADR-0012 and ADR-0013, OpenAPI gate, test infrastructure and coverage, logging, performance test, user guide and Bruno, traceability, releases, stage reviews, `brain-ingest` and `local-check` |

**How we worked.**

- Tasks were tracked as GitHub issues (53 in total), and every change went through issue → branch
  → PR → review → merge. Branch protection enforced this.
- Technical discussion happened in PR reviews and issue threads. The release was tracked on #111.
- Day-to-day coordination happened in a WhatsApp group: review requests, merge order, and who was
  available.
- Each stage ended with a review note in `brain/`, where every member added bullets.

**Contribution table.** The data comes from GitHub and `git log` on `main` as of 3 December 2026.
"Lines added" counts only merged PRs and includes documentation, so it measures volume, not value.

| Member | Commits (non-merge) | PRs merged | Lines added | PRs reviewed | Change requests | Issues opened | Brain notes added |
|:------|---:|---:|---:|---:|---:|---:|---:|
| Pranav Goyal | 117 | 36 | 17,683 | 30 | 4 | 37 | 27 |
| Tanuj Hardikkumar Shah | 106 | 43 | 4,594 | 30 | 13 | 12 | 11 |
| Aprajita Agarwal | 75 | 18 | 8,145 | 43 | 0 | 3 | 7 |
| Rudra Hardik Shroff | 66 | 19 | 6,216 | 24 | 2 | 1 | 20 |

Pranav's counts include the Stage 1 setup: the skeleton, the SRS draft and opening the task
issues. Some contributions don't show in these counts:

- Aprajita reviewed the most PRs.
- Tanuj coordinated the skill evaluations, kept the CI results log and the traceability audits,
  and published the releases.
- Rudra designed the concurrency and idempotency guarantees (ADR-0006, ADR-0007) and built the
  tests behind them (#151, #165):
  - the trigger-based fault injection that makes the retry tests deterministic;
  - the `ConcurrencyIT` race and rollback suite.

  Rudra also made the transfer and reversal demo requests runnable in Bruno and rehearsed them with
  the Bruno CLI (#163), and wrote 10 of the 21 AI-session notes.

**Disagreements.** All of them were technical, and they were settled in review threads by pointing
to the SRS or an ADR:

- the `UNIQUE` idempotency-key constraint (section 6);
- ADR-0008 dropping FR-5.6's expected and actual values (Aprajita's objection was accepted);
- `CANNOT_REVERSE_REVERSAL` being checked before the wallet lock in #98 (Rudra cited ADR-0006 §3,
  and the check moved under the lock).

One process disagreement came up in Stage 1. The test plan assumed access to Claude Code, so the
team had to agree on a tool everyone could run before finishing the evaluation (#16). The Stage 1
evaluations used Codex.

## 8. Challenges

**Technical:**

- **Proving race safety.**
  - Deadlocks were designed out with one ordered lock statement.
  - Retries happen outside the transaction, so each attempt starts fresh.
  - To make tests deterministic, we held row locks from a second JDBC connection and injected
    `40001` and `40P01` with PostgreSQL triggers, instead of adding test hooks to production code.
- **Idempotency edge cases.**
  - A request still in flight gets 409.
  - Business rejections (404, 409, 422) are stored and replayed too. 400s and 5xx responses are
    not.
  - The body is canonicalised so that equal JSON gives an equal fingerprint.
  - The key record commits with the entries.
- **Tamper evidence against the database owner.**
  - The triggers stop the app role, but the owner can switch them off. The HMAC chain makes such
    edits detectable.
  - Timestamps had to be truncated to microseconds before hashing, because PostgreSQL stores no
    more than that.
- **Reconciliation at scale.** The 19.6 s result (section 6) only showed up because the 100,000-entry
  test was written before any tuning.
- **Environments.**
  - Aprajita's laptop started without Docker and defaulted to Java 8.
  - The scripts had to work in Git Bash on Windows as well as in zsh on macOS.
  - The skill validator needs PyYAML, which wasn't installed on every laptop.

**Team and coordination:**

- **Stacked PRs and shared files.** Stacked PRs, and PRs that all edited `docs/traceability.md`,
  the ADR index or the brain maps, needed `main` merged in repeatedly. In total, 50 approvals were
  dismissed by a later commit or base change, 14 of them on Stage 1's first 17 PRs. After we
  branched from `main` where possible and agreed merge orders in advance, the rate fell to about
  one dismissal for every three PRs.
- **Access and tooling at the start.** Early on, one member's approval didn't count because their
  account didn't have write access yet. The Claude Code access gap delayed the Stage 1 evaluation.
- **One candidate for all evidence.** Four people on two operating systems needed to record their
  evidence against the same commit. We fixed one candidate SHA (`889de6e`) for CI, the demo
  rehearsals and the final traceability audit.

**AI-related:**

- **Output that sounds right but isn't.** We countered it with `AGENTS.md`, validators, required
  reviews and mutation checks (section 4).
- **Keeping secrets out of logs.** AI tools echoed values they shouldn't have (section 6). We used
  throwaway tokens for every live run, and gitleaks scans every push in CI.
- **Skill selection.** The evaluations loaded each `SKILL.md` explicitly, so they show that a skill
  behaves correctly once it is loaded. Whether an agent picks the right skill by itself is still
  untested.

## 9. Learnings and individual reflections

**As a team:**

- The database should be the last line of defence. Constraints, triggers and locks still hold when
  application code is wrong.
- A test is only evidence if it has been seen to fail.
- Requirement IDs in test Javadoc and in PRs turned the final traceability audit into a check
  rather than a search.
- AI made us much faster at writing, which made careful review more important, not less.

**Pranav Goyal (R3).** I learned to write the hardest test first. Writing the 100,000-entry
reconciliation test before tuning anything found a design defect that no review had caught. My recurring mistake was
going past what was agreed: ADRs that drifted from the contract, and PRs that did more than their
issue. I also pushed one fix after its PR had merged (D-2). Now I check designs against the exact
SRS wording and the OpenAPI file before asking for review, and I push every fix before approval.

**Aprajita Agarwal (R1).** Stacking four PRs on an unmerged one cost more than it saved. Merging
`main` again and again, and losing approvals each time, taught me to land shared pieces first and
branch from `main`. I now cite the exact SRS rule a note, ADR or test implements, and I turn
reviewers' questions into tests straight away. Checking each test by breaking the code is the habit
I'll keep.

**Rudra Hardik Shroff (R2).** Most of my extra review rounds were about points we had already
agreed, such as `JdbcClient` and the stored-response rule. I now list those points in the PR
description before asking for review. Before proposing a constraint, I check it against every
requirement that touches the same column, not just the one I'm designing for. I also learned to
keep secrets off the command line.

**Tanuj Hardikkumar Shah (R4).** Confirming the tool, the machine and the commit before an
evaluation saves a full round of rework. Reproducing a bug before accepting a fix, as with D-1, and
auditing the traceability matrix against one release candidate, made the evidence trustworthy.
Running the real Bruno CLI, not just the Java tests behind it, caught a replay assertion that could
never have passed (#143).

## 10. Limitations and future work

- **Hash chain tail.** Deleting a wallet's newest entries can't be detected without a copy of the
  chain head outside the database. Future work: publish chain heads periodically to external
  storage.
- **Database owner.** The owner role can disable the triggers. Edits are detected, not prevented.
  HMAC key rotation is not supported.
- **Authentication.** There is no end-user authentication. Admin access is one static token, with
  no rotation and no rate limiting.
- **Deployment.** The service runs as a single instance on a laptop, without TLS, a container
  image or a hosted deployment. Performance was measured on one developer laptop only.
- **Idempotency window.** Idempotency records are kept for 24 hours. A client that retries later
  could post twice, which the user guide documents as a client duty.
- **Still to do.** The live demo and skill runs happen at the viva. After it, the Stage 4 review
  note will be finished with the observed results, and #111 will be closed.

[ci]: https://github.com/pranavg18/ledger-wallet-api/actions/runs/46651720197
