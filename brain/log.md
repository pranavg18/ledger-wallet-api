---
type: log
created: 2026-11-08
author: claude-code
tags: [log]
---

# Brain log

This file is append-only. Add one line per brain-skill run or AI session, newest at the bottom.
Format: `- YYYY-MM-DD | skill/activity | who (driver) | what changed`

- 2026-11-08 | setup | claude-code (Pranav Goyal) | Created vault: PARA folders, `_schema.md`, templates, [[index]], this log
- 2026-11-08 | brain-ingest | claude-code (Pranav Goyal) | Added seed notes [[double-entry-bookkeeping]], [[idempotency-keys]], [[postgresql-concurrency-control]], [[money-as-integer-minor-units]], [[spring-transaction-management]]
- 2026-11-08 | brain-ingest | claude-code (Pranav Goyal) | Added seed notes [[agent-skills-format]], [[para-second-brain]]
- 2026-11-08 | brain-refine | claude-code (Pranav Goyal) | Filed seed notes to `resources/`; created MOCs [[ledger-domain]], [[engineering-process]]; created hub [[stage-1-requirements]]
- 2026-11-08 | ai-session | claude-code (Pranav Goyal) | [[ai-session-2026-11-08-stage-1-skeleton]]
- 2026-11-09 | ai-session | claude-code (Pranav Goyal) | [[ai-session-2026-11-09-srs-review]]
- 2026-11-27 | brain-ingest | apps05 | Added [[jakarta-bean-validation-request-input]] from the Jakarta Validation 3.1 spec, Spring MVC and Spring Boot validation docs and the Hibernate Validator guide
- 2026-11-27 | brain-ingest | apps05 | Added [[flyway-migrations-append-only-triggers]] from the Flyway migration docs, Spring Boot's Flyway how-to and the PostgreSQL 17 trigger, ALTER TABLE and privilege docs
- 2026-11-27 | brain-ingest | apps05 | Added [[uuid-v4-v7-sequential-ids]] from RFC 9562, the PostgreSQL 17/18 UUID docs and the Java 21 `UUID` Javadoc
- 2026-11-28 | brain-refine | apps05 (Aprajita Agarwal) | Applied review fixes from #19 to [[jakarta-bean-validation-request-input]], [[flyway-migrations-append-only-triggers]] and [[uuid-v4-v7-sequential-ids]]
- 2026-11-27 | brain-ingest | codex (TanujShah18) | Drafted [[testcontainers-isolated-postgresql-tests]] from the Testcontainers PostgreSQL documentation
- 2026-11-27 | brain-ingest | codex (TanujShah18) | Drafted [[github-actions-maven-gitleaks]] from the GitHub Actions Maven tutorial and Gitleaks documentation
- 2026-11-27 | brain-ingest | codex (TanujShah18) | Drafted [[openapi-3-springdoc-contract]] from the springdoc documentation
- 2026-11-27 | ai-session | codex (TanujShah18) | [[ai-session-2026-11-27-stage-1-research-notes]]
- 2026-11-28 | brain-ingest | claude-code (pranavg18) | Added [[tamper-evident-logs-hash-chains]] from Schneier and Kelsey (1999), Crosby and Wallach (USENIX Security 2009) and RFC 2104
- 2026-11-28 | brain-ingest | claude-code (pranavg18) | Added [[ledger-reconciliation-strategies]] from the PostgreSQL 17 isolation docs, Stripe's Ledger post and Square's Books post
- 2026-11-28 | brain-ingest | claude-code (pranavg18) | Added [[rfc-9457-problem-details]] from RFC 9457 and the Spring Framework error-response reference
- 2026-11-28 | ai-session | claude-code (Pranav Goyal) | [[ai-session-2026-11-28-stage-1-research-notes]]
- 2026-11-28 | brain-ingest | claude-code (rudra-shroff06) | Added [[reversals-refunds-adjustments]] from the Modern Treasury immutability post, Stripe's refund and transfer-reversal docs and the AccountingTools reversing and adjusting entry articles
- 2026-11-28 | brain-ingest | claude-code (rudra-shroff06) | Added [[testing-concurrency-in-java]] from the Java 21 `CountDownLatch`, `CyclicBarrier` and `ExecutorService` Javadoc and the Spring test-transaction docs
- 2026-11-28 | brain-ingest | claude-code (rudra-shroff06) | Added [[admin-endpoint-protection]] from the Spring Boot and Spring Security reference, the Java 21 `MessageDigest` Javadoc and OWASP API Security Top 10 2023 (API2, API5)
- 2026-11-28 | ai-session | claude-code (rudra-shroff06) | [[ai-session-2026-11-28-rudra-stage-1-research]]
- 2026-11-28 | brain-query | claude-code (pranavg18) | Drafted ADR-0008 (ledger immutability, role boundary, hash chain format); cited [[flyway-migrations-append-only-triggers]], [[tamper-evident-logs-hash-chains]], [[ledger-reconciliation-strategies]], [[uuid-v4-v7-sequential-ids]], [[double-entry-bookkeeping]]
- 2026-11-28 | ai-session | claude-code (Pranav Goyal) | [[ai-session-2026-11-28-adr-0008]]
- 2026-11-28 | brain-query | claude-code (pranavg18) | Drafted ADR-0010 (error model and catalogue) and ADR-0011 (admin token); cited [[rfc-9457-problem-details]], [[jakarta-bean-validation-request-input]], [[idempotency-keys]], [[admin-endpoint-protection]], [[reversals-refunds-adjustments]], [[spring-transaction-management]]
- 2026-11-28 | ai-session | claude-code (Pranav Goyal) | [[ai-session-2026-11-28-adr-0010-0011]]
- 2026-11-28 | brain-query | claude-code (pranavg18) | Evaluation prompt 1: why PostgreSQL instead of SQLite; cited [[postgresql-concurrency-control]]
- 2026-11-28 | brain-query | claude-code (pranavg18) | Evaluation prompt 2: trace FR-2 from brain note to test; cited [[idempotency-keys]], [[jakarta-bean-validation-request-input]], [[testing-concurrency-in-java]]
- 2026-11-28 | ai-session | claude-code (Pranav Goyal) | [[ai-session-2026-11-28-architecture-components]]
- 2026-11-28 | brain-ingest | claude-code (rudra-shroff06) | Added [[postgresql-advisory-locks]] from the PostgreSQL 17 docs (explicit locking, advisory lock functions)
- 2026-11-28 | brain-ingest | claude-code (rudra-shroff06) | Added [[postgresql-savepoints]] from the PostgreSQL 17 docs (SAVEPOINT, ROLLBACK TO, RELEASE) and the Spring SavepointManager Javadoc
- 2026-11-28 | ai-session | claude-code (rudra-shroff06) | [[ai-session-2026-11-28-rudra-stage-2-design]]
- 2026-11-28 | brain-ingest | codex | Added [[openapi-problem-examples-and-validation]] from the OpenAPI 3.1 specification and JSON Schema documentation
- 2026-11-28 | brain-ingest | codex | Added [[local-check-compose-lifecycle]] from Docker's Compose command reference
- 2026-11-29 | brain-ingest | claude-code (pranavg18) | Added [[jackson-3-strict-request-parsing]] from Jackson JSTEP-2, the Jackson 3.0 release notes, the Spring Boot 4 how-to and Boot 4.1.2's JacksonAutoConfiguration
- 2026-11-29 | brain-ingest | claude-code (pranavg18) | Added [[hmac-sha256-in-java-jca]] from the JDK 21 Mac, SecretKeySpec, ByteBuffer and HexFormat Javadoc and the JCA reference guide
- 2026-11-29 | ai-session | claude-code (Pranav Goyal) | [[ai-session-2026-11-29-pranav-stage-2-notes]]
- 2026-11-29 | ai-session | claude-code (Pranav Goyal) | [[ai-session-2026-11-29-pranav-interface-freeze]]
- 2026-11-28 | brain-refine | apps05 (Aprajita Agarwal) | moved 12, merged 0, fixed 0 links; archived the 7 Stage 1 project notes; checked all 7 AI-written seed notes against their sources, the SRS and ADR-0005 to ADR-0009, and corrected 9 claims (details in #29); every note now reachable from [[index]]
- 2026-11-29 | ai-session | codex (rudra-shroff06) | [[ai-session-2026-11-29-idempotency-review-fix]]
- 2026-11-29 | ai-session | codex (Rudra Hardik Shroff) | [[ai-session-2026-11-29-rudra-t3-2-idempotency]]
- 2026-11-30 | brain-ingest | claude-code (pranavg18) | Added [[jdbc-fetch-size-streaming]] from the pgjdbc query documentation and the Spring 7.0.10 JdbcClient and RowCallbackHandler Javadoc
- 2026-11-30 | brain-ingest | claude-code (pranavg18) | Added [[spring-startup-checks-before-traffic]] from the Spring 7.0.10 SmartInitializingSingleton, AbstractApplicationContext and SmartLifecycle Javadoc and the Spring Boot 4.1 SpringApplication and data-initialization docs
- 2026-11-30 | ai-session | claude-code (Pranav Goyal) | [[ai-session-2026-11-30-pranav-stage-3-integrity]]
- 2026-11-30 | brain-query | claude-code (pranavg18) | Rehearsal for T4.2: trace FR-5 from brain note to test; cited [[ledger-reconciliation-strategies]], [[double-entry-bookkeeping]], [[admin-endpoint-protection]], [[tamper-evident-logs-hash-chains]], [[jdbc-fetch-size-streaming]]; found the FR-5 ADR column incomplete (fixed in #129)
- 2026-11-30 | correction | claude-code (pranavg18) | [[tamper-evident-logs-hash-chains]]: no gitleaks allowlist for the dev key, which the pinned gitleaks doesn't report (ADR-0008 §5, #49)
- 2026-11-29 | ai-session | codex (Rudra Hardik Shroff) | [[ai-session-2026-11-29-rudra-t3-8-t3-9]]
- 2026-11-30 | brain-refine | codex (rudra-shroff06) | Filed [[postgresql-advisory-locks]] and [[postgresql-savepoints]] into resources, corrected post-#104 guidance and linked both from [[ledger-domain]]
- 2026-11-30 | ai-session | codex (rudra-shroff06) | [[ai-session-2026-11-30-rudra-notes-audit]]
- 2026-11-30 | brain-refine | apps05 (Aprajita Agarwal) | moved 8, merged 0, fixed 0 links; filed all 8 inbox notes to resources/ and linked them from [[ledger-domain]], [[engineering-process]] and [[index]]; linked the 7 Stage 2 AI-session notes, [[ai-session-2026-11-30-pranav-stage-3-integrity]] [[ai-session-2026-11-29-rudra-t3-8-t3-9]] and [[stage-4-knowledge-share-pranav]] from [[engineering-process]], which no MOC reached before; checked the two codex notes (Compose `up --wait` and `down --volumes`, OpenAPI 3.1 examples and JSON Schema 2020-12) against their sources, all correct; checked the HMAC, Jackson, fetch-size and startup-check notes' implications against the code (`HmacSha256EntryHasher`, `StrictJsonInputConfiguration`, `JdbcReconciliationQueries`, `HmacKeyCheckConfiguration`, and `SystemAccountInitializer` in #101), which follows them; the advisory-lock and savepoint implications are for T3.2's implementation, still open in [#107](https://github.com/pranavg18/ledger-wallet-api/pull/107); no duplicates found
- 2026-11-30 | brain-ingest | claude-code (apps05) | Added [[keyset-pagination-opaque-cursors]] from the PostgreSQL 17 LIMIT and OFFSET docs and RFC 4648 (base64url, padding)
- 2026-11-30 | brain-ingest | claude-code (apps05) | Added [[explain-plans-in-integration-tests]] from the PostgreSQL 17 EXPLAIN, Using EXPLAIN, planner-configuration and SET docs
- 2026-11-30 | ai-session | claude-code (Aprajita Agarwal) | [[ai-session-2026-11-30-aprajita-stage-3-ledger]]
- 2026-11-30 | ai-session | codex (rudra-shroff06) | [[ai-session-2026-11-30-rudra-t3-12-concurrency-rollback]]
- 2026-12-01 | brain-ingest | TanujShah18 (Codex) | Stage 2 and Stage 3 evaluations passed in disposable copies. Each tested extending an existing note, adding and linking one new note, and logging an unavailable source without creating a note. Results are in [the test plan](../docs/testing.md#brain-ingest-evaluations-for-stages-2-and-3).
- 2026-12-01 | brain-query | claude-code (pranavg18) | Evaluation prompt 1 (Stage 3): why PostgreSQL instead of SQLite; cited [[postgresql-concurrency-control]], [[flyway-migrations-append-only-triggers]], [[testcontainers-isolated-postgresql-tests]]
- 2026-12-01 | brain-query | claude-code (pranavg18) | Evaluation prompt 2 (Stage 3): trace FR-2 from brain note to test; cited [[idempotency-keys]], [[postgresql-advisory-locks]], [[postgresql-savepoints]], [[testing-concurrency-in-java]], [[postgresql-concurrency-control]], [[jakarta-bean-validation-request-input]]
- 2026-12-01 | brain-ingest | claude-code (rudra-shroff06) | Added [[postgresql-fault-injection-with-triggers]] from the PostgreSQL 17 PL/pgSQL errors, sequence functions, CREATE FUNCTION and error-code docs
- 2026-12-01 | brain-ingest | claude-code (rudra-shroff06) | Added [[sqlstate-retry-classification]] from the JDK 21 SQLException Javadoc, Spring Framework 7.0.10's sql-error-codes.xml, SQLErrorCodeSQLExceptionTranslator and DAO exception Javadoc, and the PostgreSQL 17 error codes
- 2026-12-01 | ai-session | claude-code (rudra-shroff06) | [[ai-session-2026-12-01-rudra-stage-3-notes]]
- 2026-12-01 | ai-session | claude-code (rudra-shroff06) | [[ai-session-2026-12-01-rudra-t3-16-simulate-transfer]]
- 2026-12-01 | brain-query | claude-code (rudra-shroff06) | Prepared [[stage-4-knowledge-share-rudra]] (T4.4, T4.1, T4.2) from ADR-0006, ADR-0007, ADR-0011, the merged code and tests, and [[postgresql-advisory-locks]], [[postgresql-savepoints]], [[sqlstate-retry-classification]]; every class and test name checked against main
- 2026-12-01 | brain-ingest | claude-code (rudra-shroff06) | Added [[bruno-collections-as-demo-scripts]] from the Bruno docs on variables, runtime variables and `bru run`
- 2026-12-01 | brain-ingest | claude-code (rudra-shroff06) | Added [[secrets-on-the-command-line]] from proc_pid_cmdline(5), the Win32_Process class, the Bash HISTCONTROL docs, about_PSReadLine and the Bruno CLI docs
- 2026-12-01 | ai-session | claude-code (rudra-shroff06) | [[ai-session-2026-12-01-rudra-stage-4-prep]]
- 2026-12-01 | ai-session | claude-code (Aprajita Agarwal) | [[stage-4-knowledge-share-aprajita]]: the FR-1 walkthrough (T4.3), the knowledge-share outline (T4.4) and the FR-1 demo segment script (T4.1)
- 2026-12-01 | brain-ingest | codex (TanujShah18) | Added [[sqlite-type-affinity]] from SQLite's Datatypes and STRICT Tables documentation for the #111 traceability audit.
- 2026-12-03 | brain-refine | claude-code (pranavg18) | moved 7, merged 0, fixed 0 links; filed every inbox note into resources/ ([[bruno-collections-as-demo-scripts]], [[explain-plans-in-integration-tests]], [[keyset-pagination-opaque-cursors]], [[postgresql-fault-injection-with-triggers]], [[secrets-on-the-command-line]], [[sqlite-type-affinity]], [[sqlstate-retry-classification]]), all already on an area MOC; no duplicates found; spot-checked [[sqlstate-retry-classification]] against spring-jdbc 7.0.10 (PostgreSQL maps 55P03, 40001 and 40P01 as the note says)
