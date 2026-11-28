# Architecture and Design

> **Status:** preliminary outline from Stage 1, being filled in during Stage 2. The full design
> (ER diagram, sequence diagrams, provider interfaces) is the Stage 2 deliverable (SE-2, tasks
> T2.2, T2.6, T2.10 and T2.13 in `IMPLEMENTATION_PLAN.md`). Diagrams are written in Mermaid so
> that they render on GitHub and in Obsidian, and source copies live in `diagrams/`.

## 1. Goals that shape the design

1. **Correctness over everything:** balanced transactions, no lost updates, immutable history
   (FR-3, FR-4, NFR-INT-*).
2. **The database is the last line of defence:** constraints and triggers enforce the invariants
   even if application code is wrong.
3. **Testable layers:** domain rules are pure Java and unit-tested. Persistence sits behind
   interfaces (SE-6).

## 2. Component view

The components every Stage 3 task builds, by layer (NFR-MNT-1). Names match the integration
contracts in `IMPLEMENTATION_PLAN.md` section 4 and ADR-0005 to ADR-0011. The Java signatures are
fixed by the interface freeze (T2.16). The owner of each component is in section 3.3.

```mermaid
flowchart TB
    subgraph web["Servlet filter chain (before Spring MVC)"]
        F1[AdminTokenFilter]
    end
    subgraph api["api: HTTP only"]
        I1[IdempotencyKeyInterceptor]
        C1[UserController / WalletController]
        C2[DepositController / TransferController]
        C3[TransactionController / ReversalController]
        C4[ReconciliationController]
        EH[GlobalExceptionHandler + ProblemResponseWriter + ProblemType]
    end
    subgraph service["service: use cases, owns DB transactions"]
        S0[RetryOnConcurrencyFailure]
        S1[IdempotencyService]
        S2[UserService / WalletService]
        S3[DepositService / TransferService / ReversalService]
        S4[LedgerPostingService]
        S5[ReconciliationService / HashChainService]
        S6[HmacKeyVerifier / SystemAccountInitializer]
        S7[IdempotencyPurgeJob]
    end
    subgraph domain["domain: pure Java, no Spring, no SQL"]
        D1[Money]
        D2[LedgerTransaction / Entry / PostingCommand]
        D3[BalancingRule]
        D4[EntryHasher]
        D5[ErrorCode / DomainException]
    end
    subgraph repository["repository: provider interfaces + JdbcClient implementations"]
        P1[UserRepository / WalletRepository]
        P2[LedgerRepository / LedgerMetadataRepository]
        P3[IdempotencyRepository]
        P4[ReconciliationQueries]
        P5[Clock / IdGenerator]
    end
    F1 --> api
    I1 --> C2
    I1 --> C3
    C1 --> S2
    C2 --> S0
    C3 --> S0
    C4 --> S5
    S0 --> S1 --> S3 --> S4
    S4 --> D4
    S3 --> D2
    S4 --> D3
    service --> repository
    repository --> DB[(PostgreSQL 17)]
```

What each part does:

| Component | Layer | Job | Decided in |
|---|---|---|---|
| `AdminTokenFilter` | filter | Checks `X-Admin-Token` on every admin path, any method, before anything else | ADR-0011 |
| `IdempotencyKeyInterceptor` | api | Validates the `Idempotency-Key` header on the three money-moving `POST`s, before the body is read | ADR-0007, ADR-0010 §4 |
| Controllers | api | Map HTTP to a service call and back. No logic, no transactions | NFR-MNT-1 |
| `GlobalExceptionHandler`, `ProblemResponseWriter`, `ProblemType` | api | Turn every failure into a catalogued RFC 9457 problem. `ProblemType` maps each `ErrorCode` to its status, title and type | ADR-0010 §6 |
| `RetryOnConcurrencyFailure` | service | Retries `40001`/`40P01` up to 3 times, outside the transaction, then 503 | ADR-0006 §4 |
| `IdempotencyService` | service | Opens the READ COMMITTED transaction, takes the key lock, looks up the key, runs the action in a savepoint, stores the response | ADR-0007 |
| `DepositService`, `TransferService`, `ReversalService` | service | Check what needs no rows, build a `PostingCommand`, call the posting engine | FR-1.6, FR-2, FR-4 |
| `LedgerPostingService` | service | Locks every wallet in one ordered statement, checks under the lock, assigns `seq`, calls `EntryHasher`, writes entries and balances | ADR-0005, ADR-0006 §3, ADR-0008 §6 |
| `UserService`, `WalletService` | service | Users, wallets, the statement and balance reads | FR-1 |
| `ReconciliationService`, `HashChainService` | service | One REPEATABLE READ READ ONLY snapshot, the FR-5.2 to FR-5.5 checks, the report | FR-5, ADR-0008 §4 |
| `IdempotencyPurgeJob` | service | Hourly `@Scheduled` job that deletes idempotency records older than 24 h, measured by `Clock` | ADR-0007 §5, FR-2.7 |
| `HmacKeyVerifier`, `SystemAccountInitializer` | service | Startup only: the key check, and one system account per supported currency | ADR-0008 §5, FR-1.7 |
| `ErrorCode`, `DomainException` | domain | What went wrong, without any HTTP detail. Services and repositories throw only these | ADR-0010 §6 |
| `EntryHasher` | domain | Builds the ADR-0008 message and returns the HMAC. The key is injected, and it does no I/O | ADR-0008 §3 |
| `Money`, `LedgerTransaction`, `Entry`, `PostingCommand`, `BalancingRule` | domain | The model and its rules: integer minor units, signed entries that sum to zero per currency | ADR-0004, ADR-0005, NFR-INT-1 |
| Repositories, `ReconciliationQueries` | repository | All SQL, through `JdbcClient` with bound parameters | ADR-0009, NFR-SEC-6 |
| `Clock`, `IdGenerator` | repository | Time (truncated to microseconds) and IDs (UUID v4 / v7), swappable in tests | C-4, ADR-0005, ADR-0008 §3 |

## 3. Layers and provider interfaces

### 3.1 Dependency rules (NFR-MNT-1)

- `api` → `service` → `domain` and `repository`. `repository` may use `domain` types. `domain`
  depends on nothing but the JDK.
- Only `service` starts or ends database transactions. Controllers never see SQL, and services
  never see HTTP types (`HttpServletRequest`, `ResponseEntity`).
- `config` wires everything together. It holds the Spring configuration, the Jackson settings
  (ADR-0010 §6) and the properties `ledger.admin-token` and `ledger.hmac-key`.
- The ArchUnit test in T3.5 enforces these rules in CI.

### 3.2 Why provider interfaces (SE-6, C-4)

Everything that touches the outside world sits behind an interface in `repository`, as
`AGENTS.md` places them, so tests can swap it out:

- the database: every repository;
- the clock: `Clock`, so the 24 h purge (FR-2.7) can be tested with a fake clock;
- ID generation: `IdGenerator`, so tests can use fixed IDs.

The PostgreSQL implementations use `JdbcClient` (ADR-0009). Integration tests run them against
Testcontainers as `ledger_app` (ADR-0008 §2). Unit tests of services use in-memory fakes.

### 3.3 Interfaces merged in the interface freeze (T2.16)

The methods listed here are indicative. Each owner fixes the exact signatures and Javadoc in
their T2.16 PR.

| Interface | Package | Owner | Main methods | Used by |
|---|---|---|---|---|
| `Clock` | repository | Aprajita | `Instant now()` (truncated to microseconds) | every writer, the purge |
| `IdGenerator` | repository | Aprajita | `UUID newV4()`, `UUID newV7()` | services |
| `UserRepository` | repository | Aprajita | insert, find by ID | `UserService` |
| `WalletRepository` | repository | Aprajita | insert, find by ID, `lockForPosting(Set<UUID>)` (the only locking method, ADR-0006 §2), update balance | `WalletService`, `LedgerPostingService` |
| `LedgerRepository` | repository | Aprajita | insert transaction and entries, chain head (`max(seq)` and its `hmac`), entries for a transaction, statement page | posting, reversal, `GET /transactions/{id}` |
| `LedgerPostingService` | service | Aprajita | `post(PostingCommand)` inside the caller's transaction | deposit, transfer, reversal |
| `IdempotencyRepository` | repository | Rudra | try-lock key (`pg_try_advisory_xact_lock`), find by key, insert, delete older than | `IdempotencyService`, `IdempotencyPurgeJob` |
| `IdempotencyService` | service | Rudra | `execute(key, fingerprint, action)` | money-moving controllers |
| `RetryOnConcurrencyFailure` | service | Rudra | runs a unit of work with the FR-3.4 retries | money-moving controllers |
| `EntryHasher` | domain | Pranav | `hash(entry, transaction, previousHash)` | `LedgerPostingService`, `HashChainService` |
| `HashChainService` | service | Pranav | `verify(walletId)` → discrepancies | `ReconciliationService` |
| `LedgerMetadataRepository` | repository | Pranav | find, insert if absent | `HmacKeyVerifier` |
| `ReconciliationQueries` | repository | Pranav | the FR-5.2 to FR-5.4 aggregates | `ReconciliationService` |
| `ErrorCode`, `DomainException`, `FieldViolation` | domain | Pranav | the service-facing error identifiers, and the exception services and repositories throw | everyone |
| `ProblemType` | api | Pranav | the full catalogue: code, status, title, type; `of(ErrorCode)` | `GlobalExceptionHandler`, `AdminTokenFilter` |
| `AdminTokenFilter` | api (filter) | Pranav | a servlet filter | admin routes |
| E2E test base and fixtures | test | Tanuj | `fundedWallet(amount)` and similar | every E2E test |

## 4. Request pipeline

Every money-moving request passes through the components in this order. The sequence diagrams
in T2.6 draw these same steps. The order of the error checks is ADR-0010 §4.

1. **`AdminTokenFilter`** (admin paths only): 401 `ADMIN_TOKEN_INVALID` on failure. Nothing else
   runs (ADR-0011).
2. **Spring MVC mapping**: route, method, `consumes`/`produces` (404, 405, 406, 415).
3. **`IdempotencyKeyInterceptor`**: the header rules of FR-2.2 (400).
4. **Argument resolution**: path ID, then the body through Jackson and Bean Validation (400
   `VALIDATION_FAILED`).
5. **Controller → `RetryOnConcurrencyFailure`**: everything below runs once per attempt, at most 4
   times (ADR-0006 §4).
6. **`IdempotencyService`**: begins the READ COMMITTED transaction, tries the key lock through
   `IdempotencyRepository` (`pg_try_advisory_xact_lock`, 409 if held), then looks up the key, which either replays the
   stored response or gives 422 on a different fingerprint, and sets a savepoint (ADR-0007 §3).
7. **Use-case service** (`TransferService`, …): checks that need no rows (`SAME_WALLET`), then
   builds the `PostingCommand`.
8. **`LedgerPostingService`**: `lockForPosting` (one `SELECT … ORDER BY id FOR UPDATE`), the
   business checks under the lock in the SRS order, `seq = max(seq) + 1`, the previous `hmac`,
   `EntryHasher`, then inserting the transaction and entries and updating balances
   (ADR-0006 §3).
9. **Back in `IdempotencyService`**: on a business rejection, roll back to the savepoint. Then
   insert the record with the response and commit (FR-2.6).
10. **Any 5xx**: the whole transaction rolls back, record included (NFR-REL-1).
    `GlobalExceptionHandler` writes the problem.

Reads (`GET` wallet, statement, transaction) skip steps 1, 3, 5, 6, 8 and 9. Reconciliation skips
steps 3 to 9 and runs one REPEATABLE READ READ ONLY transaction instead (FR-5.1).

The Stage 1 draft of this flow inserted the key first and updated it at the end. ADR-0007 replaced
that, because it would make a second request wait instead of getting 409 (FR-2.5).

## 5. Deployment view

The local API runs on the developer's JVM. Docker Compose starts PostgreSQL and stores its data
in the `ledger-pgdata` volume. Integration tests use disposable PostgreSQL containers on the
developer machine and in CI.
[Mermaid source](diagrams/deployment.mmd)

```mermaid
flowchart LR
    subgraph developer["Developer machine"]
        direction LR
        client["Local HTTP client"]
        api["Ledger Wallet API (Java 21 JVM)"]
        subgraph compose["Docker Compose"]
            direction TB
            localDb[("PostgreSQL 17")]
            localVolume[("ledger-pgdata volume")]
            localDb --> localVolume
        end
        client -->|"HTTP to localhost:8080"| api
        api -->|"JDBC as ledger_app (runtime)"| localDb
        api -->|"Flyway at startup as ledger_owner"| localDb
        localTests["Local integration tests (Maven verify)"]
        localTestDb[("Disposable PostgreSQL 17")]
        localTests -->|"Testcontainers"| localTestDb
    end

    subgraph ci["GitHub Actions runner (ubuntu-latest)"]
        direction LR
        build["build-and-test (JDK 21 and Maven Wrapper)"]
        testDb[("Disposable PostgreSQL 17")]
        build -->|"Integration tests via Testcontainers"| testDb
    end
```

- **Local.** `./mvnw spring-boot:run` starts the PostgreSQL service defined in
  [`compose.yaml`](../compose.yaml). The API accepts HTTP requests on port 8080 by default.
  On startup Flyway migrates as `ledger_owner`, which owns the tables, and the application then
  connects as `ledger_app`, which owns nothing (FR-4.1, ADR-0008 §2). Both roles come from
  [`docker/postgres-init`](../docker/postgres-init/01-create-roles.sql); an older volume needs
  `docker compose down -v` once.
  Running `./mvnw verify` locally starts a separate PostgreSQL container for integration tests.
- **CI.** The [workflow](../.github/workflows/ci.yml) runs on pushes and pull requests. The
  `build-and-test` job runs lint and Maven verification. `secret-scan` and `validate-docs` run as
  separate jobs. The CI test database is created for the test run (TQ-5, NFR-DB-3).

The release 1.0 deployment target is local. Deployment beyond the developer machine remains
open under TBD-3.

## 6. Data model

The six tables of NFR-DB-1, with the columns and constraints decided in
[ADR-0005](adr/0005-ledger-schema-and-sign-convention.md) (ledger schema),
[ADR-0007](adr/0007-idempotency-keys.md) (`idempotency_keys`) and ADR-0008 (`ledger_metadata`).
[Mermaid source](diagrams/er.mmd)

```mermaid
erDiagram
    USERS |o--o{ WALLETS : "owns (user_id NULL = system account)"
    WALLETS ||--o{ LEDGER_ENTRIES : "posted to (wallet_id, currency)"
    LEDGER_TRANSACTIONS ||--|{ LEDGER_ENTRIES : "consists of (sum = 0)"
    LEDGER_TRANSACTIONS |o--o| LEDGER_TRANSACTIONS : "reverses"
    IDEMPOTENCY_KEYS |o..o| LEDGER_TRANSACTIONS : "same key, no FK"

    USERS {
        uuid id PK
        text name
        text email UK "unique on lower(email)"
        timestamptz created_at
    }
    WALLETS {
        uuid id PK "UNIQUE (id, currency)"
        uuid user_id FK "NULL for system accounts"
        char(3) currency "UNIQUE NULLS NOT DISTINCT (user_id, currency)"
        bigint balance_minor "cached; >= 0 unless system account"
        timestamptz created_at
    }
    LEDGER_TRANSACTIONS {
        uuid id PK "UUID v7"
        text type "DEPOSIT, TRANSFER or REVERSAL"
        text description "nullable; reason for a reversal"
        text idempotency_key "no FK, not unique"
        uuid reverses_transaction_id FK, UK "set only on a REVERSAL"
        timestamptz created_at
    }
    LEDGER_ENTRIES {
        uuid id PK "UUID v7"
        uuid transaction_id FK "indexed"
        uuid wallet_id FK "FK (wallet_id, currency)"
        char(3) currency FK
        bigint amount_minor "signed, never 0"
        bigint seq "UNIQUE (wallet_id, seq), from 1"
        bytea hmac "32 bytes"
    }
    IDEMPOTENCY_KEYS {
        varchar(255) idempotency_key PK
        bytea request_fingerprint "32 bytes"
        smallint response_status "201, 404, 409 or 422"
        varchar(100) response_content_type
        text response_body
        timestamptz created_at "indexed for the 24 h purge"
    }
    LEDGER_METADATA {
        text name PK
        bytea value
        timestamptz created_at
    }
```

- **Sign convention (TBD-2):** `amount_minor` is signed from the holder's view, negative = debit
  and positive = credit. A transaction's entries sum to zero (NFR-INT-1), and a wallet's
  `balance_minor` equals the sum of its entries (NFR-INT-4).
- **System funding accounts (FR-1.7):** rows in `wallets` with `user_id` NULL, one per currency.
- **Dashed line:** `idempotency_keys` and `ledger_transactions` share the key value but have no
  foreign key in either direction, because records are purged after 24 hours (FR-2.7) while the
  ledger is append-only (FR-4.1).
- **Ordering:** each wallet's entries are ordered by `seq`, which drives the hash chain (FR-4.6)
  and the statement cursor (FR-1.5). IDs are never used for ordering.
- **Append-only:** `ledger_transactions`, `ledger_entries` and `ledger_metadata` reject every
  `UPDATE`, `DELETE` and `TRUNCATE` (FR-4.1, ADR-0008).

Constraints the diagram can't show:

| Table | Constraint | Source |
|---|---|---|
| `users` | unique index on `lower(email)` | FR-1.1, NFR-DB-2 |
| `wallets` | `UNIQUE NULLS NOT DISTINCT (user_id, currency)` | FR-1.2, FR-1.7, NFR-DB-2 |
| `wallets` | `UNIQUE (id, currency)`, target of the entries' composite FK | NFR-DB-2 |
| `wallets` | `CHECK (user_id IS NULL OR balance_minor >= 0)` | NFR-INT-5, BR-2, NFR-DB-2 |
| `ledger_transactions` | `CHECK (type IN ('DEPOSIT', 'TRANSFER', 'REVERSAL'))` | FR-4.5 |
| `ledger_transactions` | `UNIQUE (reverses_transaction_id)` | FR-4.3, NFR-DB-2 |
| `ledger_transactions` | `CHECK ((type = 'REVERSAL') = (reverses_transaction_id IS NOT NULL))` | FR-4.2, FR-4.5 |
| `ledger_entries` | `FOREIGN KEY (wallet_id, currency) REFERENCES wallets (id, currency)` | NFR-DB-2 |
| `ledger_entries` | `CHECK (amount_minor <> 0)` | NFR-DB-2 |
| `ledger_entries` | `UNIQUE (wallet_id, seq)`, `CHECK (seq >= 1)` | FR-4.6, FR-1.5 |
| `ledger_entries` | `CHECK (octet_length(hmac) = 32)` | FR-4.6, ADR-0008 |
| `idempotency_keys` | `CHECK (octet_length(request_fingerprint) = 32)`, `CHECK (response_status IN (201, 404, 409, 422))` | FR-2.6, FR-2.10 |
| `ledger_metadata` | `CHECK (name <> 'hmac_key_check' OR octet_length(value) = 32)` | FR-4.6, ADR-0008 |

### Domain model

The `domain` package holds the ledger's rules as plain Java records, with no SQL or HTTP
(NFR-MNT-1). `Money` already exists ([ADR-0004](adr/0004-integer-minor-units-for-money.md));
`LedgerTransaction`, `Entry`, `TransactionType` and `Wallet` are the shapes T3.1 implements, and
T2.16 freezes the interfaces that use them. [Mermaid source](diagrams/class-domain.mmd)

```mermaid
classDiagram
    direction TB

    class Money {
        <<record>>
        +long minorUnits
        +Currency currency
        +ofMinor(long, String)$ Money
        +zero(Currency)$ Money
        +plus(Money) Money
        +minus(Money) Money
        +negate() Money
        +isPositive() boolean
        +isNegative() boolean
        +toDecimalString() String
    }

    class TransactionType {
        <<enumeration>>
        DEPOSIT
        TRANSFER
        REVERSAL
    }

    class LedgerTransaction {
        <<record>>
        +UUID id
        +TransactionType type
        +String description
        +String idempotencyKey
        +UUID reversesTransactionId
        +Instant createdAt
        +List~Entry~ entries
    }

    class Entry {
        <<record>>
        +UUID id
        +UUID transactionId
        +UUID walletId
        +Money amount
        +long seq
        +byte[] hmac
    }

    class Wallet {
        <<record>>
        +UUID id
        +UUID userId
        +Money balance
        +Instant createdAt
        +isSystemAccount() boolean
        +apply(Money) Wallet
    }

    LedgerTransaction "1" *-- "2..*" Entry : entries
    LedgerTransaction --> TransactionType : type
    LedgerTransaction "0..1" ..> "0..1" LedgerTransaction : reverses
    Entry --> Money : amount
    Wallet --> Money : balance
    Entry ..> Wallet : posted to

    note for LedgerTransaction "Entries sum to zero per currency (NFR-INT-1).<br>reversesTransactionId is set only on a REVERSAL.<br>createdAt is truncated to microseconds (ADR-0008)."
    note for Entry "amount is signed and never zero (TBD-2).<br>seq and hmac are set by the posting engine<br>under the wallet lock (ADR-0006, ADR-0008)."
    note for Wallet "apply rejects a negative balance<br>unless userId is null (NFR-INT-5, BR-2)."
```

- **`Money`** is the only type that carries an amount. Arithmetic is overflow-checked and never
  mixes currencies (NFR-INT-2, NFR-SEC-2).
- **`LedgerTransaction`** is built only from its full list of entries and rejects itself if they
  don't sum to zero in every currency, so an unbalanced transaction can't reach the database
  (NFR-INT-1). FR-4.5's fields map one to one onto `ledger_transactions`.
- **`Entry`** maps onto `ledger_entries`; its `Money` holds `amount_minor` and `currency`. `seq` and
  `hmac` are known only once the posting engine holds the wallet lock (ADR-0006 §3, ADR-0008).
- **`Wallet`** carries the cached balance. `apply` returns the wallet with an amount added, and
  rejects a negative result for user wallets while letting system funding accounts go negative
  (NFR-INT-5, BR-2). The database `CHECK` is the backstop.
