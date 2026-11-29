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
| `ADMIN_TOKEN` | _none_ | Required for reversals and `/api/v1/admin/*` (from Stage 3) |
| `LEDGER_HMAC_KEY` | fixed dev-only key for local runs and tests | Secret key for the ledger hash chain. Any other environment must set its own, or the API refuses to start (FR-4.6, NFR-PORT-1; from Stage 3) |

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
```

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

### Reconciliation

An admin can check the whole ledger at any time (FR-5). Start the app with `ADMIN_TOKEN` set,
and send the same value in `X-Admin-Token`:

```bash
curl -s localhost:8080/api/v1/admin/reconciliation -H "X-Admin-Token: $ADMIN_TOKEN"
```

The run reads one consistent snapshot of the database and changes nothing, so it's safe while
transfers are running: a transfer that commits mid-run is either wholly in the report or wholly
out of it (FR-5.1). In our tests it takes about half a second for 100,000 entries, against a 5 s budget
(NFR-PERF-2). It checks that:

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

#### Seeing tamper detection locally

This walkthrough edits the ledger the way someone with database owner access could, and shows
that reconciliation catches it (FR-4.1, FR-4.6, FR-5). **Use it only on the local Compose
database:** the edit can't be undone, so you'll delete the database afterwards.
`ReconciliationTamperDetectionIT` runs these same steps on every build.

1. Make at least one deposit, and run reconciliation: it is `BALANCED`.
2. Open `psql` in the database container as the table owner, and pick an entry:

   ```bash
   docker compose exec postgres psql -U ledger_owner -d ledger
   ```

   ```sql
   SELECT id, wallet_id, seq, amount_minor FROM ledger_entries ORDER BY wallet_id, seq;
   ```

3. Try to change that entry. The append-only trigger rejects it, even for the owner:

   ```sql
   UPDATE ledger_entries SET amount_minor = amount_minor + 100 WHERE id = '<entryId>';
   -- ERROR:  ledger table ledger_entries is append-only: UPDATE rejected
   ```

4. Now do what only the owner or a superuser can: switch the trigger off, make the edit, and
   switch it back on, in one transaction:

   ```sql
   BEGIN;
   ALTER TABLE ledger_entries DISABLE TRIGGER ledger_entries_reject_update_delete;
   UPDATE ledger_entries SET amount_minor = amount_minor + 100 WHERE id = '<entryId>';
   ALTER TABLE ledger_entries ENABLE ALWAYS TRIGGER ledger_entries_reject_update_delete;
   COMMIT;
   ```

5. Run reconciliation again. It is `DISCREPANCY`, and the one edited row shows up four times:
   - `CURRENCY_NOT_ZERO` for the entry's currency, with `actualMinor` 100;
   - `UNBALANCED_TRANSACTION` for its transaction, with `actualMinor` 100;
   - `BALANCE_MISMATCH` for its wallet: the entries now sum to 100 more than the cached balance;
   - `HASH_CHAIN_BROKEN` for that entry: its stored HMAC no longer matches its content, and
     without `LEDGER_HMAC_KEY` nobody can compute a matching one.
6. Delete the database with `docker compose down -v`. The next `./mvnw spring-boot:run` starts a
   fresh one.

Editing only a cached balance, which the application's own role is allowed to do
(`UPDATE wallets SET balance_minor = balance_minor + 1 WHERE id = '<walletId>'`), shows up as a
single `BALANCE_MISMATCH`.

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
