# Stage 4 demo rehearsal

This is the planned live sequence for T4.1. Record the commit and observed results after a run
against the implemented API. The expected results below are rehearsal checks.
Tanuj's [quality and release outline](stage-4-quality-knowledge-share.md) covers the T4.4 knowledge share.

## Before the demo

1. Check out the release candidate and record its SHA. Use JDK 21, Docker, a fresh disposable
   PostgreSQL database, and the local Bruno environment from the
   [user guide](user-guide.md).
2. Configure the admin token privately in the API environment and the corresponding local Bruno
   environment. Use the same development HMAC key for local-check and the demo app, since
   both use the same database. Leave both invocations on the project default or supply the same
   local value to both. The Maven `spring-boot:run` configuration activates the `local`
   profile. When starting the packaged JAR directly for the demo, activate that profile
   explicitly to use the same default development key. Keep the token and key out of the
   collection and screen recording.
3. Run `./mvnw clean` after switching versions so `local-check` starts the candidate JAR. Leave
   port 8080 free for the live local-check run. Have the
   [OpenAPI contract](openapi.yaml), [traceability matrix](traceability.md), and
   [test plan](testing.md) open for the walkthrough.
4. Use INR minor units throughout. Keep the IDs for both wallets and the first transfer.
   Use a fresh UUID v4 idempotency key per mutation and reuse it only for the intended replay.

## Bruno walkthrough

| Presenter | Live action | Expected evidence |
| --- | --- | --- |
| Tanuj | Run local-check first. When it stops its API process, start the demo app and send the health request from Bruno. | Build, suite, startup and health all pass. The health request to the demo instance returns UP. |
| Aprajita | Create two users and one INR wallet for each. Read the source balance, deposit 10,000 paise into it, then read its entries and the deposit transaction. | The wallet starts at zero and becomes 10,000. The deposit contains a debit and credit, and the transaction identifies the system-account leg. FR-1 and FR-4.7. |
| Aprajita | Walk through FR-1 from the double-entry-bookkeeping brain note linked in the matrix to ADR-0005, the merged code and test. Show the database immutability integration-test evidence. | The links resolve from the matrix. The evidence shows the application role cannot mutate the append-only ledger. FR-4.1. |
| Rudra | Transfer 1,000 from source to destination (Bruno **Transfer**), then resend it with the same key (**Replay transfer**). | The original returns 201. The replay returns the stored response with Idempotent-Replayed true, and the balances remain 9,000 and 1,000. FR-2. |
| Rudra | Send two transfers of 6,000 from the same source to the destination at the same time using two independent clients and fresh keys (**Concurrent transfer**, from two clients started together). | One returns 201, one returns 422 INSUFFICIENT_FUNDS, and balances are 3,000 and 7,000. FR-3. |
| Rudra | Reverse the original 1,000 transfer with the admin token, a fresh key, and a reason (**Reverse transaction**, which targets the saved `transferId`). Submit the reversal again as a new operation with a different key (**Reverse transaction again**). | Reversal returns 201 with mirrored entries. Balances become 4,000 and 6,000. The second operation returns 409 ALREADY_REVERSED. FR-4.2–FR-4.4. |
| Pranav | Run the three Bruno reconciliation requests. Show the automated tamper-detection findings as the last demo step. | The requests return 200 with BALANCED, 401 with a challenge, and 406. The automated test shows how reconciliation reports a discrepancy. FR-5. |

For the parallel-client step, start the two clients together and wait for both responses before
reading the balances. A single Bruno request queue sends them sequentially. Retain both responses
and the resulting balances. If running the
full simulate-transfer skill afterward, use fresh wallets so amounts and prior reversals from
the Bruno walkthrough cannot affect that run. Pranav also runs brain-query against the final
traceability evidence.

## v1.0.0 candidate rehearsal

On 1 December 2026, Bruno CLI 4.4.0 ran against the packaged 1.0.0 JAR from [`889de6e`](https://github.com/pranavg18/ledger-wallet-api/commit/889de6e78094812f2fe46b6e36000a1ed6d80e03)
with the `local` profile, JDK 21, and a disposable Compose PostgreSQL 17 database. All
28 requests, 40 assertions, and 8 scripted tests passed.

| Step | Observed result |
| --- | --- |
| Health and setup | Health returned 200 UP. Two users and two INR wallets were created, both with zero balance. |
| Deposit and replay | Both returned 201 with matching bodies. The replay header was present, the balances were 10,000 and 0, and the retrieved transaction had one system-account leg. The wallet entries request returned 200. |
| Transfer and replay | Both returned 201 with matching bodies. The replay header was present and balances stayed at 9,000 and 1,000. |
| Concurrent transfers | Separate Bruno processes returned 201 and 422 `INSUFFICIENT_FUNDS`. Balances were 3,000 and 7,000. |
| Reversal | The first attempt returned 201 and the second returned 409 `ALREADY_REVERSED`. Final balances were 4,000 and 6,000. |
| Reconciliation | The authenticated report returned 200 BALANCED with no discrepancies. The missing-token and incompatible Accept requests returned 401 and 406. |
| simulate-transfer rehearsal | All 12 checks passed on fresh wallets, with balances 3,000 and 7,000 and a BALANCED report. |

The Windows Git Bash `local-check` rehearsal passed on the same commit with JDK 21.0.9
and Docker 29.9.3. Build took 10 s, Maven verification took 237 s (216 unit tests and
184 integration tests, zero failures), and the 1.0.0 JAR started in 10 s. Health returned
UP and the listener stopped. The Bruno rehearsal listener also stopped. The disposable
Compose database was removed after both runs.

This records the technical rehearsal. Each presenter still runs their assigned segment
in the team demo.

## Windows local-check rehearsal

On 29 November 2026, Tanuj's Windows environment ran Git Bash and Docker against
main at 6deca0a with [#95](https://github.com/pranavg18/ledger-wallet-api/pull/95)
and [#108](https://github.com/pranavg18/ledger-wallet-api/pull/108) applied in a disposable
checkout. Build passed in 8 s, Maven verification in 54 s, and the packaged API started
in 8 s. The health endpoint returned UP, the API listener stopped, and the disposable
Compose resources were removed. This was a skill rehearsal. Record the full live demo
on the release candidate below.

A follow-up on the actual [main merge commit 81b1e40](https://github.com/pranavg18/ledger-wallet-api/commit/81b1e400abe8eacb6b9820da5c52c0ff545097e3) also passed with no HMAC key configured in the shell. Build took 16 s, verification 85 s, and packaged startup 9 s. Health returned UP on port 18097. The API listener stopped and the disposable database was removed.

The Windows preflight on [main at 46a5902](https://github.com/pranavg18/ledger-wallet-api/commit/46a59021c0c945f1722162ae6416446aacf4787c)
used Git Bash, JDK 21.0.9, Docker 29.9.3 and the default development HMAC key. Build,
Maven verification and startup took 27 s, 93 s and 12 s. Health returned UP on port
18097, the API listener closed, and the disposable Compose resources were removed.

On 1 December 2026, Windows Git Bash ran `local-check` on
[main at `2db7e2e`](https://github.com/pranavg18/ledger-wallet-api/commit/2db7e2e26aa3b248ff8aef2449f751c6abf6b7c4)
with the default development HMAC key and disposable Compose PostgreSQL. Build took 32 s,
Maven verification took 197 s (216 unit and 184 integration tests, zero failures), and
startup took 14 s. Health returned UP on port 18137. The listener stopped and the
disposable database was removed. The full OpenAPI comparison and captured reconciliation 401
schema check passed from the same build. Repeat the skill on the final release candidate.

## Reconciliation rehearsal

On main at [9a5153e](https://github.com/pranavg18/ledger-wallet-api/commit/9a5153e084816299c4cd49ff06417221f587fa30),
Windows and a disposable PostgreSQL database verified the HTTP reconciliation step. The
request without a token returned 401 with `WWW-Authenticate`. A valid token with
`Accept: application/json` returned 200 BALANCED with zero entries and no discrepancies.
With `Accept: text/plain`, the same token returned 406. See the
[live reconciliation evidence](testing.md#live-reconciliation-rehearsal-fr-5).
On 30 November 2026, Bruno CLI 4.4.0 ran the three reconciliation requests from
[PR #129 at f052975](https://github.com/pranavg18/ledger-wallet-api/pull/129/commits/f052975ba109e68cad6d5871923252be6a560fa4)
against the local API at
[46a5902](https://github.com/pranavg18/ledger-wallet-api/commit/46a59021c0c945f1722162ae6416446aacf4787c)
with a fresh, disposable PostgreSQL database. The responses were 200, 401 with
`WWW-Authenticate`, and 406. All four tests and five assertions passed, and the API
listener and Compose resources were removed.

Repeat the Bruno flow on the release candidate after posting deposits and transfers.

## Bruno health rehearsal

Bruno CLI 4.4.0 ran the checked-in health request from the `api-client` collection
against [main at 46a5902](https://github.com/pranavg18/ledger-wallet-api/commit/46a59021c0c945f1722162ae6416446aacf4787c)
with the `local-alt-port` environment and `baseUrl` set to `http://localhost:18099`.
The request passed both assertions. It returned HTTP 200 with status UP.
The API stopped and the disposable Compose database was removed after the check.

## Integrated local rehearsal

On 30 November 2026, Windows Git Bash ran `local-check` on the assembled transfer and
reversal stack at local commit `45f80ba`. The stack combined
[main at `df79c55`](https://github.com/pranavg18/ledger-wallet-api/commit/df79c55),
[#121 at `c34ddd2`](https://github.com/pranavg18/ledger-wallet-api/commit/c34ddd2)
and [#122 at `59ea1c9`](https://github.com/pranavg18/ledger-wallet-api/commit/59ea1c9),
plus the logging and OpenAPI changes under review at the time. Build took 6 s, verification 128 s,
and startup 12 s. Health returned UP on port 18105, and the skill stopped its API listener.

A second run used Bruno CLI 4.4.0 for health, deposit and replay, and the three reconciliation
requests. A local HTTP harness drove the parallel clients and checked the intermediate balances.
The database was disposable and was removed after the run.

| Check | Result |
| --- | --- |
| Deposit and replay | Two HTTP 201 responses for one deposit. The source held 10,000 paise, the destination held zero, and the transaction showed two entries with one system-account leg. |
| Transfer and replay | The two HTTP 201 bodies were byte-identical. Balances were 9,000 and 1,000 paise. |
| Concurrent transfers | One HTTP 201 and one HTTP 422 `INSUFFICIENT_FUNDS`. Balances were 3,000 and 7,000 paise. |
| Reversal | Mirrored entries in HTTP 201. A new reversal attempt returned 409 `ALREADY_REVERSED`. Balances were 4,000 and 6,000 paise. |
| Reconciliation | Bruno passed the 200, 401 and 406 cases. The authenticated report was BALANCED with four transactions, eight entries and no discrepancies. |

The rehearsal used unmerged transfer and reversal branches. Repeat it and record the final
release-candidate SHA during the live walkthrough.

## Bruno transfer and reversal rehearsal

On 1 December 2026, Bruno CLI 4.4.0 ran the transfer and reversal requests against `main` at
[b050251](https://github.com/pranavg18/ledger-wallet-api/commit/b050251) with the collection
changes from this PR. The API ran from the packaged jar with the `local` profile on a fresh Compose
PostgreSQL 17 volume. This replaces the local HTTP harness used in the integrated rehearsal above:
before these changes, `Transfer` made a new key on every send, so it couldn't be replayed, and
`Reverse transaction` targeted the deposit's `transactionId`.

| Run | Requests | Result |
| --- | --- | --- |
| 1, one `bru run` | `Create user` and `Create INR wallet` twice, then `Deposit`, `Replay deposit`, `Transfer`, `Replay transfer` | All 8 passed, with every assertion and test. The second wallet became the source, so the transfer needed no IDs set by hand. The replay returned the same transaction with `Idempotent-Replayed: true`, and its body was identical to the original's. Balances were 9,000 and 1,000. |
| 2, two `bru run` processes started together | `Concurrent transfer`, with the two wallet IDs passed in | One 201 (51 ms) and one 422 `INSUFFICIENT_FUNDS` (202 ms: it waited for the first transfer's wallet lock). Both tests passed. Balances were 3,000 and 7,000. |
| 3, one `bru run` | `Reverse transaction`, `Reverse transaction again`, with the transfer ID passed in | 201 `REVERSAL` that `reversesTransactionId` the transfer, then 409 `ALREADY_REVERSED`. All assertions passed. Balances were 4,000 and 6,000. |

Every balance matches the expected column of the walkthrough. In the Bruno app the requests share
variables, so the IDs flow from one request to the next without being passed in. The CLI runs 2 and
3 passed them in only because each `bru run` process starts empty.

## Rehearsal record

| Date | Candidate SHA | Demonstrated checks and evidence | Follow-ups |
| --- | --- | --- | --- |
| Pending | Pending | Record Bruno results, each live skill result, and requirement walkthrough links. | Run after the business endpoints and their Bruno requests land. |
