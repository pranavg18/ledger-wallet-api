# User Guide

How to run the Ledger Wallet API and use its endpoints.

## 1. Prerequisites

| Tool | Version | Check |
|---|---|---|
| JDK | 21 or newer | `java -version` |
| Docker | Docker Desktop, Colima (macOS) or WSL2 + Docker (Windows) | `docker info` |
| Git | any recent version | `git --version` |

You don't need to install Maven: use `./mvnw` (or `mvnw.cmd` on Windows).

## 2. Run locally

### Development with the Maven Wrapper

```bash
git clone <repo-url> && cd ledger-wallet-api
./mvnw spring-boot:run
```

This starts PostgreSQL from `compose.yaml` (port 5432), applies migrations, and serves the API on
http://localhost:8080. Check it:

```bash
curl -s localhost:8080/actuator/health
```

Check that the response has `"status":"UP"`. It can also include health groups.

Stop the API with Ctrl+C. Stop the database with `docker compose down` (add `-v` to also delete
its data).

### Packaged JAR for the release and demo

From the repository root, build the executable JAR, start PostgreSQL, and launch the app:

```bash
./mvnw clean package -DskipTests
docker compose up -d
SPRING_PROFILES_ACTIVE=local java -jar target/ledger-wallet-api-*.jar
```

In PowerShell, use these commands from the repository root:

```powershell
.\mvnw.cmd clean package -DskipTests
docker compose up -d
$env:SPRING_PROFILES_ACTIVE = 'local'
java -jar (Get-Item target/ledger-wallet-api-*.jar).FullName
```

The Maven `spring-boot:run` goal selects the `local` profile automatically. When launching the
JAR, select it explicitly to load the development HMAC key. If neither the profile nor
`LEDGER_HMAC_KEY` is set, startup stops with an error about the missing key.

To use reversal or reconciliation, set `ADMIN_TOKEN` in the shell before launching the JAR.
In Bash or zsh, enter your token at the hidden prompt, then launch the app:

```bash
printf 'Local admin token: '
read -rs ADMIN_TOKEN && export ADMIN_TOKEN
printf '\n'
SPRING_PROFILES_ACTIVE=local java -jar target/ledger-wallet-api-*.jar
```

In PowerShell, enter it at the hidden prompt before running the launch command above:

```powershell
$secret = Read-Host 'Local admin token' -AsSecureString
$env:ADMIN_TOKEN = [System.Net.NetworkCredential]::new('', $secret).Password
```

Supply the same value in the client's `X-Admin-Token` header. Before starting the demo, check that
`http://localhost:8080/actuator/health` reports `"status":"UP"`.

### Configuration

| Env var | Default | Purpose |
|---|---|---|
| `PORT` | `8080` | HTTP port |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | local compose values (`ledger_app`) | Database connection the API runs as (when not using compose) |
| `DB_OWNER_USERNAME` / `DB_OWNER_PASSWORD` | `ledger_owner` | Role Flyway migrates as at startup; it owns the tables (ADR-0008 §2) |
| `LEDGER_SUPPORTED_CURRENCIES` | `INR,USD,EUR` | ISO 4217 codes wallets may use; each gets a system funding account at startup (FR-1.2, FR-1.7) |
| `ADMIN_TOKEN` | _none_ | Required for reversals and reconciliation. Use the same value in the client's `X-Admin-Token` header |
| `LEDGER_HMAC_KEY` | fixed dev-only key for local runs and tests | Secret key for the ledger hash chain. Any other environment must set its own, or the API refuses to start. Keep it the same for the life of a database: the first start records a check value, and a different key on that database stops startup (FR-4.6, NFR-PORT-1; from Stage 3) |

## 3. Run the tests

```bash
./mvnw test      # unit tests only, no Docker needed
./mvnw verify    # everything: lint + unit + integration (starts a throwaway PostgreSQL)
```

Or ask Claude Code to "run local check" (the `local-check` skill).

Open `http://localhost:8080/swagger-ui/index.html` with the app running to browse the API
contract. The UI loads the checked-in contract from `/openapi.yaml`. The separate
`/v3/api-docs` endpoint describes the running implementation.

## 4. Using the API (Stage 3)

Full contract: [`openapi.yaml`](openapi.yaml). Amounts are **integers in minor units** (paise for
INR): `10000` = ₹100.00.

### Client duties for money-moving requests

- Generate one fresh, globally unique `Idempotency-Key` for each deposit, transfer or reversal.
  A UUID v4 is recommended. Keep the original key, endpoint and request body together.
- When retrying the same operation within 24 hours of the first send, reuse the same key and
  request. A stored response is replayed with `Idempotent-Replayed: true`. Using a stored key
  with a different request returns HTTP 422 `IDEMPOTENCY_KEY_REUSED`.
- If the API returns 409 `IDEMPOTENCY_REQUEST_IN_PROGRESS`, wait briefly and retry the
  same operation with the same key and request. This response is not stored (FR-2.5).
- Input validation (400), authentication (401), and rolled-back server failures (5xx) do
  not leave a stored response. Correct the input or credentials, or wait for recovery, then
  retry the intended operation with the same key within the retry window (FR-2.6).
  If the error is `IDEMPOTENCY_KEY_MISSING` or `IDEMPOTENCY_KEY_INVALID`, supply a
  valid key.
- Business rejections (404, 409, or 422) are stored and replayed. For example, if a
  transfer returns 422 `INSUFFICIENT_FUNDS`, fund the wallet and submit the transfer
  as a new operation with a fresh key. Reusing the original key returns the stored
  422 (FR-2.6).
- Do not retry an operation more than 24 hours after first sending it. Once its record is purged,
  the same key can move money again. If the outcome is uncertain, check the ledger before
  deciding whether to initiate a new operation.

See [ADR-0007](adr/0007-idempotency-keys.md) and [SRS v1.3](srs.md) (A-4, FR-2.2–FR-2.7).

### Users and wallets

Replace `<userId>` with the returned user ID to create a wallet. Use the returned wallet ID to
read its balance or list its entries (FR-1.1–FR-1.5).

```bash
# Create a user and an INR wallet
curl -s -X POST localhost:8080/api/v1/users -H 'Content-Type: application/json' \
  -d '{"name":"Asha","email":"asha@example.test"}'
curl -s -X POST 'http://localhost:8080/api/v1/users/<userId>/wallets' -H 'Content-Type: application/json' \
  -d '{"currency":"INR"}'

# Read the wallet and its balance, then its entries, newest first
curl -s localhost:8080/api/v1/wallets/<walletId>
curl -s 'localhost:8080/api/v1/wallets/<walletId>/entries?limit=50'
```

- **Users.** The email is trimmed, and must have exactly one `@`, text on each side, no spaces
  and at most 254 characters. Emails are unique ignoring case: `Asha@x.com` after `asha@x.com`
  gives 409 `EMAIL_ALREADY_EXISTS`.
- **Wallets.** One per user per currency (409 `WALLET_ALREADY_EXISTS`), in a supported currency
  (`INR`, `USD`, `EUR` by default; anything else is 400). A new wallet's `balanceMinor` is 0, and
  only deposits, transfers and reversals change it. An unknown user is 404 `USER_NOT_FOUND`.
- **Entries.** `limit` is 1 to 200 (default 50). When more entries remain, the response has a
  `nextCursor`; pass it back as `cursor` for the next page. It is `null` on the last page. Treat
  the cursor as opaque.
- **System accounts.** Each currency's funding account is internal: its ID returns 404
  `WALLET_NOT_FOUND`, but its entries appear in transaction responses with `systemAccount: true`.

### Deposits

Deposits fund a wallet from the internal funding account (FR-1.6). Replace `<walletId>` with
the wallet ID. Run the key assignment once for this operation and keep the value for retries.

```bash
DEPOSIT_KEY=$(uuidgen)
curl -s -X POST localhost:8080/api/v1/deposits -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $DEPOSIT_KEY" -d '{"walletId":"<walletId>","amountMinor":10000,"currency":"INR"}'
```

- **201** returns the transaction with both entries: the wallet's credit, and the funding account's
  debit marked `systemAccount: true`. An optional `description` of up to 255 characters is kept.
- **Retrying** with the same key and body returns the first response again, with
  `Idempotent-Replayed: true`, and moves no money. The same key with a different body is 422
  `IDEMPOTENCY_KEY_REUSED`.
- **Errors**, in the order they are checked: 400 `VALIDATION_FAILED` for a bad amount (1 to 10¹²
  minor units) or a currency that isn't an ISO 4217 code; 404 `WALLET_NOT_FOUND` for an unknown
  wallet or a funding account; 422 `CURRENCY_MISMATCH` for a currency other than the wallet's. The
  404 and 422 are stored with the key, so a retry gets the same answer.

### Transfers

Transfers move funds between wallets in the same currency (FR-2, FR-3). Replace `<a>` and `<b>`
with the source and destination wallet IDs. Keep the key for retries of this transfer.

```bash
TRANSFER_KEY=$(uuidgen)
curl -s -X POST localhost:8080/api/v1/transfers -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $TRANSFER_KEY" \
  -d '{"sourceWalletId":"<a>","destinationWalletId":"<b>","amountMinor":1000,"currency":"INR"}'
```

### Transactions and reversals

Read the original transaction and its entries by ID. An admin can correct it by posting a
reversal with a reason, an admin token and a dedicated idempotency key (FR-4.2, FR-4.7).

```bash
curl -s localhost:8080/api/v1/transactions/<transactionId>

# Reverse it once; set ADMIN_TOKEN in the local environment
REVERSAL_KEY=$(uuidgen)
curl -s -X POST localhost:8080/api/v1/transactions/<transactionId>/reversals \
  -H "X-Admin-Token: $ADMIN_TOKEN" -H "Idempotency-Key: $REVERSAL_KEY" \
  -H 'Content-Type: application/json' -d '{"reason":"Correcting the original operation"}'
```

The response lists every entry with its signed `amountMinor`. The system funding account's side
of a deposit is marked `systemAccount: true`; its wallet ID returns 404 on the wallet endpoints.
An unknown transaction ID is 404 `TRANSACTION_NOT_FOUND`.
The reversal is a new immutable transaction with each original entry's sign flipped. A second
reversal returns 409 `ALREADY_REVERSED`; reversing a reversal returns 422
`CANNOT_REVERSE_REVERSAL`. If the original recipient has already spent the funds, the reversal
returns 422 `INSUFFICIENT_FUNDS`. The original transaction remains readable.

### Reconciliation

An admin can check the whole ledger at any time (FR-5). Start the app with `ADMIN_TOKEN` set,
and send the same value in `X-Admin-Token`:

```bash
curl -s localhost:8080/api/v1/admin/reconciliation -H "X-Admin-Token: $ADMIN_TOKEN"
```

The run reads one consistent snapshot of the database and changes nothing, so it's safe while
transfers are running: a transfer that commits mid-run is either wholly in the report or wholly
out of it (FR-5.1). In our tests it takes about half a second for 100,000 entries, against a 5 s
budget (NFR-PERF-2). It checks that:

- every currency's entries sum to zero, i.e. debits equal credits (FR-5.2);
- every transaction's entries sum to zero (FR-5.3);
- every wallet's cached `balanceMinor` equals the sum of its entries (FR-5.4);
- every wallet's hash chain is intact, system accounts included (FR-5.5, FR-4.6).

A successful run is always 200, whatever it found. The body's `status` is `BALANCED` when
nothing was found and `DISCREPANCY` otherwise. It also has `checkedAt` (UTC), `counts` of
transactions, entries and wallets, `totals` with each currency's `debitsMinor` and
`creditsMinor`, and the `discrepancies` in check order:

| `type` | `id` | `expectedMinor` / `expected` | `actualMinor` / `actual` |
|---|---|---|---|
| `CURRENCY_NOT_ZERO` | the currency code | `0` | the sum of all its entries |
| `UNBALANCED_TRANSACTION` | the transaction ID | `0` | the sum of its entries |
| `BALANCE_MISMATCH` | the wallet ID | the sum of its entries | the cached `balanceMinor` |
| `HASH_CHAIN_BROKEN` | the entry ID | the recomputed HMAC (hex) | the stored HMAC (hex) |

A request without the right token gets 401 `ADMIN_TOKEN_INVALID`, and every request does while
`ADMIN_TOKEN` is unset. A client that won't accept JSON gets 406 `NOT_ACCEPTABLE`.

A discrepancy means the database was changed outside the API, because the API only ever appends
balanced, chained entries. Don't edit rows to make the report go away: the ledger tables are
append-only, and the edit itself would be reported. Find out what changed and from where, and
correct real mistakes with a reversal (FR-4.2).

In Bruno, the **Reconciliation** folder has the request with the token, without it (401) and
without accepting JSON (406). Set `adminToken` in the selected environment. It's a secret
variable, so Bruno keeps its value on your machine and never writes it to the environment file.

#### What a discrepancy looks like

Reconciliation only reads, and so do the steps above. Never edit a local or demo ledger to see a
discrepancy: the ledger tables are append-only, so the edit could never be undone. The automated
tests show it instead, each on its own throwaway database, on every `./mvnw verify` (FR-4.1,
FR-4.6, FR-5).

`ReconciliationTamperDetectionIT` posts one genuine deposit, and reconciliation reports it as
`BALANCED`. The test then edits one of its entries the way someone with database owner access
could. The append-only trigger rejects the edit, even for the owner, so the test switches the
trigger off, adds 100 to the entry's amount, and switches the trigger back on. The next run is
`DISCREPANCY`, and the one edited row shows up four times, in check order:

- `CURRENCY_NOT_ZERO` for the entry's currency, with `actualMinor` 100;
- `UNBALANCED_TRANSACTION` for its transaction, with `actualMinor` 100;
- `BALANCE_MISMATCH` for its wallet: the entries now sum to 100 more than the cached balance;
- `HASH_CHAIN_BROKEN` for that entry: its stored HMAC no longer matches its content, and without
  `LEDGER_HMAC_KEY` nobody can compute a matching one.

`ReconciliationEndpointIT` changes only a wallet's cached balance, which the application's own
database role is allowed to update. That shows up as a single `BALANCE_MISMATCH`, and the run
leaves the balance as it found it.

### Bruno collection

In Bruno, select **Open Collection** and open the [`api-client`](../api-client) folder. Select
`local` for port 8080 or `local-alt-port` for port 8081. With the app running, try **Health →
Get health**. The other folders are ready for the feature owners to add requests as each endpoint
lands. Keep admin tokens in an untracked local environment or Bruno's local secret storage.
The shared environments contain only localhost URLs.

## 5. Troubleshooting

| Symptom | Fix |
|---|---|
| `Could not find a valid Docker environment` in tests | Start Docker Desktop or Colima |
| `Connection refused` on port 5432 | Another PostgreSQL is using 5432. Stop it, or change the port mapping in `compose.yaml` and set `DB_URL` |
| `Port 8080 already in use` | `PORT=8081 ./mvnw spring-boot:run` |
| `password authentication failed for user "ledger_owner"` (or `"ledger_app"`) at startup | Your database volume predates the two roles, so they were never created (the PostgreSQL log says `Role "ledger_owner" does not exist`). Run `docker compose down -v` once (this deletes local data), then start again |
| Spotless check failed | `./mvnw spotless:apply` |
