# User Guide

How to run the Ledger Wallet API and use it. Business endpoints are added in Stage 3. Until then,
only the health check works. Each section below is filled in as its feature lands.

## 1. Prerequisites

| Tool | Version | Check |
|---|---|---|
| JDK | 21 or newer | `java -version` |
| Docker | Docker Desktop, Colima (macOS) or WSL2 + Docker (Windows) | `docker info` |
| Git | any recent version | `git --version` |

You don't need to install Maven: use `./mvnw` (or `mvnw.cmd` on Windows).

## 2. Run locally

```bash
git clone <repo-url> && cd ledger-wallet-api
./mvnw spring-boot:run
```

This starts PostgreSQL from `compose.yaml` (port 5432), applies migrations, and serves the API on
http://localhost:8080. Check it:

```bash
curl -s localhost:8080/actuator/health      # {"status":"UP"}
```

Stop the API with Ctrl+C. Stop the database with `docker compose down` (add `-v` to also delete
its data).

### Configuration

| Env var | Default | Purpose |
|---|---|---|
| `PORT` | `8080` | HTTP port |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | local compose values (`ledger_app`) | Database connection the API runs as (when not using compose) |
| `DB_OWNER_USERNAME` / `DB_OWNER_PASSWORD` | `ledger_owner` | Role Flyway migrates as at startup; it owns the tables (ADR-0008 §2) |
| `LEDGER_SUPPORTED_CURRENCIES` | `INR,USD,EUR` | ISO 4217 codes wallets may use; each gets a system funding account at startup (FR-1.2, FR-1.7) |
| `ADMIN_TOKEN` | _none_ | Required for reversals and `/api/v1/admin/*` (from Stage 3) |
| `LEDGER_HMAC_KEY` | fixed dev-only key for local runs and tests | Secret key for the ledger hash chain. Any other environment must set its own, or the API refuses to start (FR-4.6, NFR-PORT-1; from Stage 3) |

## 3. Run the tests

```bash
./mvnw test      # unit tests only, no Docker needed
./mvnw verify    # everything: lint + unit + integration (starts a throwaway PostgreSQL)
```

Or ask Claude Code to "run local check" (the `local-check` skill).

## 4. Using the API (Stage 3)

Full contract: [`openapi.yaml`](openapi.yaml). Amounts are **integers in minor units** (paise for
INR): `10000` = ₹100.00.

### Client duties for money-moving requests

- Generate one fresh, globally unique `Idempotency-Key` for each deposit, transfer or reversal.
  A UUID v4 is recommended. Keep the original key, endpoint and request body together.
- When retrying the same operation within 24 hours of the first send, reuse the same key and
  request. A stored response is replayed with `Idempotent-Replayed: true`. Using a stored key
  with a different request returns HTTP 422 `IDEMPOTENCY_KEY_REUSED`.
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

An admin runs the read-only reconciliation report (FR-5). Set `ADMIN_TOKEN` locally before using
this example.

```bash
curl -s localhost:8080/api/v1/admin/reconciliation -H "X-Admin-Token: $ADMIN_TOKEN"
```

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
