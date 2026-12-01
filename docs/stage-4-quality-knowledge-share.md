# Stage 4 knowledge share — Quality and release evidence

Use this outline for T4.4. Open the linked files before the walkthrough and use the
release candidate for any live command.

## Walkthrough

1. **Show the PostgreSQL test boundary.** Open the [shared E2E base](../src/test/java/com/ledgerwallet/e2e/E2eTestBase.java)
   and the [database health test](../src/test/java/com/ledgerwallet/e2e/DatabaseHealthE2EIT.java).
   Explain how Testcontainers gives a test context disposable PostgreSQL and why health
   needs to change from 200 UP to 503 DOWN when that database stops.
2. **Follow CI from push to evidence.** Open the [workflow](../.github/workflows/ci.yml).
   Maven verifies behavior, JaCoCo checks at least 80% line coverage for each of the domain
   and service layers, and [ArchUnit](../src/test/java/com/ledgerwallet/ArchitectureTest.java)
   checks layer dependencies. Point to the separate secret scan and documentation validators.
3. **Show where OpenAPI drift is caught.** Open [ADR-0012](adr/0012-openapi-contract-and-drift.md),
   the [published contract](openapi.yaml), and the [HTTP test that exports the live description](../src/test/java/com/ledgerwallet/e2e/ApiDocumentationE2EIT.java).
   Swagger UI serves the reviewed contract. CI compares every generated public operation and
   validates a real reconciliation 401 body against the generated response schema. The
   [full gate](https://github.com/pranavg18/ledger-wallet-api/pull/148) was checked against a
   missing reversal operation and a transfer idempotency key marked optional.
4. **Explain what goes in a request log.** Show the [HTTP redaction test](../src/test/java/com/ledgerwallet/api/MoneyRequestLoggingIT.java).
   The log has the operation, outcome, status, and transaction ID when available. The API supplies
   the committed ID, including from the stored response on a successful replay. The deposit,
   transfer, and reversal tests check those IDs. The transfer and reversal assertions wait for
   the filter to finish logging after the response, as documented in [D-4](https://github.com/pranavg18/ledger-wallet-api/issues/157).
5. **Close with reproducible evidence.** Show the [transfer benchmark procedure](testing.md#transfer-performance-nfr-perf-1)
   and the [demo rehearsal record](demo.md). Explain why 20 clients get distinct wallet pairs,
   why warm-up is excluded, and why the 200 ms threshold uses p95. Show the exact commit and check
   results before signing off on a release. Record the benchmark only after a valid API run.

## Questions to practice

- How does the full drift check report a missing operation or a changed required header?
- How would a layer violation surface even when an HTTP integration test passes?
- Why must an HTTP failure or replay invalidate the benchmark sample set?
- Which evidence must the team collect on the final candidate before publishing a release?
