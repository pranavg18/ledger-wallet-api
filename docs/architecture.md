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
| `Clock` | repository | Aprajita | `Instant now()` (truncated to microseconds); `SystemClock` | every writer, the purge |
| `IdGenerator` | repository | Aprajita | `UUID newV4()`, `UUID newV7()`; `RandomIdGenerator` (in-house v7) | services |
| `UserRepository` | repository | Aprajita | `insert`, `findById` | `UserService` |
| `WalletRepository` | repository | Aprajita | `insert`, `insertSystemAccountIfAbsent`, `findById`, `findSystemAccount(Currency)`, `lockForPosting(Set<UUID>)` (the only locking method, ADR-0006 §2), `updateBalance` | `WalletService`, `SystemAccountInitializer`, deposits, `LedgerPostingService` |
| `LedgerRepository` | repository | Aprajita | `insert`, `findChainHead` (`max(seq)` and its `hmac`), `findReversalOf`, `findTransaction`, `findStatementPage` | posting, reversal, `GET /transactions/{id}`, the statement |
| `LedgerPostingService` | service | Aprajita | `LedgerTransaction post(PostingCommand)` inside the caller's transaction; checks under the lock in this order: 404 for a client-named wallet, `CURRENCY_MISMATCH`, `ALREADY_REVERSED`, `CANNOT_REVERSE_REVERSAL`, `INSUFFICIENT_FUNDS` | deposit, transfer, reversal |
| `IdempotencyRepository` | repository | Rudra | `tryLock(key)`, `findByKey(key)`, `insert(record)`, `deleteOlderThan(cutoff)` | `IdempotencyService`, `IdempotencyPurgeJob` |
| `IdempotencyService` | service | Rudra | `execute(key, fingerprint, action)` returns `Result(Response, replayed)`; action supplies exact status, content type and body | money-moving controllers |
| `RetryOnConcurrencyFailure` / `DefaultRetryOnConcurrencyFailure` | service | Rudra | `<T> execute(Supplier<T> work)` retries SQLSTATE 40001/40P01 at most 3 times, 10 to 50 ms apart; every attempt calls the idempotency service, which opens a fresh transaction | money-moving controllers |
| `StoredResponseRenderer` / `ApiStoredResponseRenderer` | service / api | Rudra | Renders stored RFC 9457 errors and `TransactionView` successes into the same bytes used for live responses | `DefaultIdempotencyService`, money-moving controllers |
| `EntryHasher` | domain | Pranav | `byte[] hash(EntryHashInput entry, byte[] previousHash)`; static `genesis()` (32 zero bytes, a chain's starting hash); `HmacSha256EntryHasher` | `LedgerPostingService`, `HashChainService` |
| `HashChainService` | service | Pranav | `List<Discrepancy> verifyAll()`, every wallet in one streamed pass (FR-5.5, NFR-PERF-2); `List<Discrepancy> verify(UUID walletId)`, one wallet; `HmacHashChainService` | `ReconciliationService` (`verifyAll`) |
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
7. **Use-case service** (`TransferService`, …): builds the `PostingCommand`. The transfer factory
   runs the one check that needs no rows, `SAME_WALLET`.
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

[ADR-0013](adr/0013-local-release-and-demo.md) proposes the same single-machine setup
for release 1.0 and the course demo (TBD-3).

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
(NFR-MNT-1). `Money` is [ADR-0004](adr/0004-integer-minor-units-for-money.md). T2.16 added
`LedgerTransaction`, `Entry`, `TransactionType`, `Wallet` and `PostingCommand`, whose constructors
reject anything that breaks a ledger rule, and `LedgerPostingService` (T3.1) writes them.
[Mermaid source](diagrams/class-domain.mmd)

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

    class PostingCommand {
        <<record>>
        +TransactionType type
        +List~Leg~ legs
        +String description
        +String idempotencyKey
        +UUID reversesTransactionId
        +deposit(UUID, UUID, Money, String, String)$ PostingCommand
        +transfer(UUID, UUID, Money, String, String)$ PostingCommand
        +reversal(LedgerTransaction, String, String)$ PostingCommand
        +walletIds() Set~UUID~
    }

    class Leg {
        <<record>>
        +UUID walletId
        +Money amount
        +boolean namedByClient
    }

    LedgerTransaction "1" *-- "2..*" Entry : entries
    PostingCommand "1" *-- "2..*" Leg : legs
    PostingCommand --> TransactionType : type
    Leg --> Money : amount
    PostingCommand ..> LedgerTransaction : posted as
    LedgerTransaction --> TransactionType : type
    LedgerTransaction "0..1" ..> "0..1" LedgerTransaction : reverses
    Entry --> Money : amount
    Wallet --> Money : balance
    Entry ..> Wallet : posted to

    note for LedgerTransaction "Entries sum to zero per currency (NFR-INT-1).<br>reversesTransactionId is set only on a REVERSAL.<br>createdAt is truncated to microseconds (ADR-0008)."
    note for Entry "amount is signed and never zero (TBD-2).<br>seq and hmac are set by the posting engine<br>under the wallet lock (ADR-0006, ADR-0008)."
    note for Wallet "apply rejects a negative balance<br>unless userId is null (NFR-INT-5, BR-2)."
    note for PostingCommand "Legs balance per currency (NFR-INT-1).<br>transfer() rejects SAME_WALLET before any lock.<br>Every other check runs in the engine, under the lock."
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

## 7. Sequence diagrams

The three flows of T2.6, drawn with the components of section 2 and the request pipeline of
section 4. They follow ADR-0006 (lock order, checks under the lock, retries), ADR-0007
(idempotency), ADR-0008 (hash chain), ADR-0010 (which error wins) and ADR-0011 (admin token).
Repositories are folded into the `PostgreSQL 17` lifeline, with the SQL they run.

### 7.1 Transfer (FR-2, FR-3)

[Mermaid source](diagrams/sequence-transfer.mmd)

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant MVC as Spring MVC +<br/>IdempotencyKeyInterceptor
    participant Ctl as TransferController
    participant Retry as RetryOnConcurrencyFailure
    participant Idem as IdempotencyService
    participant Svc as TransferService
    participant Post as LedgerPostingService
    participant Hash as EntryHasher
    participant DB as PostgreSQL 17

    Client->>MVC: POST /api/v1/transfers<br/>Idempotency-Key: K, JSON body
    Note over MVC: Route, method and media types first (404, 405, 406, 415)
    alt header missing or malformed (FR-2.2)
        MVC-->>Client: 400 IDEMPOTENCY_KEY_MISSING or IDEMPOTENCY_KEY_INVALID
    else body fails Jackson or Bean Validation
        MVC-->>Client: 400 VALIDATION_FAILED
    end
    Note over Client,MVC: No 400 ever creates an idempotency record (FR-2.6)
    MVC->>Ctl: transfer(K, request)
    Ctl->>Ctl: fingerprint = SHA-256(method, path, canonical body) (FR-2.10)
    Ctl->>Retry: run(unit of work)

    loop attempt 1 to 4, a fresh transaction each time (ADR-0006 §4)
        Retry->>Idem: execute(K, fingerprint, action)
        Idem->>DB: BEGIN ISOLATION LEVEL READ COMMITTED
        Idem->>DB: SELECT pg_try_advisory_xact_lock(lockId(K))
        alt lock not granted: same key in flight (FR-2.5)
            Idem->>DB: ROLLBACK
            Idem-->>Ctl: 409 IDEMPOTENCY_REQUEST_IN_PROGRESS, no record
        else lock granted
            Idem->>DB: SELECT … FROM idempotency_keys WHERE idempotency_key = K
            alt record found, same fingerprint (FR-2.3)
                Idem->>DB: end the transaction, nothing written
                Idem-->>Ctl: stored status and body, Idempotent-Replayed: true
            else record found, different fingerprint (FR-2.4)
                Idem->>DB: ROLLBACK
                Idem-->>Ctl: 422 IDEMPOTENCY_KEY_REUSED, no record
            else no record: run the action
                Idem->>DB: SAVEPOINT
                Idem->>Svc: action.run()
                Svc->>Svc: SAME_WALLET check, no rows needed (FR-2.9 first)
                Svc->>Post: post(PostingCommand: source −amount, destination +amount)
                Post->>DB: SELECT id, user_id, currency, balance_minor FROM wallets<br/>WHERE id IN (source, destination) ORDER BY id FOR UPDATE
                Note over Post,DB: One statement locks both wallets in ascending ID order (FR-3.3)
                Post->>Post: under the lock: WALLET_NOT_FOUND (missing or system account),<br/>CURRENCY_MISMATCH, INSUFFICIENT_FUNDS (FR-2.9 order)
                alt a business rule fails
                    Post-->>Idem: DomainException (404 or 422)
                    Idem->>DB: ROLLBACK TO SAVEPOINT (wallet locks released, key lock kept)
                else all checks pass
                    loop for each wallet
                        Post->>DB: SELECT max(seq) and that entry's hmac (chain head)
                        Post->>Hash: hash(entry, transaction, previous hmac)
                        Hash-->>Post: HMAC-SHA-256 (ADR-0008)
                    end
                    Post->>DB: INSERT ledger_transactions (TRANSFER) and 2 ledger_entries (sum = 0)
                    Post->>DB: UPDATE wallets SET balance_minor (both wallets)
                    Post-->>Svc: LedgerTransaction
                    Svc-->>Idem: 201 response
                end
                Idem->>DB: INSERT idempotency_keys (K, fingerprint, status, content type, exact body)
                Idem->>DB: COMMIT (ledger writes, balances and record together, FR-2.6)
                Idem-->>Ctl: 201 Created, or the stored 404 or 422
            end
        end
        opt SQLSTATE 40001 or 40P01 anywhere above
            Note over Retry,DB: Whole transaction rolled back, key lock included.<br/>Pause 10 to 50 ms, then the next attempt (FR-3.4)
        end
    end
    Note over Retry: After 4 failed attempts: 503 CONCURRENCY_RETRY_EXHAUSTED.<br/>Any other 5xx rolls back everything and stores no record (NFR-REL-1)
    Ctl-->>Client: response (problem+json for errors, ADR-0010)
```

- **The key lock comes first and never waits.** `pg_try_advisory_xact_lock` is taken before the
  savepoint and before any wallet lock, so a second request with the same key gets 409 at once
  (FR-2.5) and can't take part in a deadlock.
- **Wallets are locked by one statement** with `ORDER BY id FOR UPDATE`, so A→B and B→A take
  their locks in the same order (FR-3.3). The funds check runs only once the lock is held, which
  is why the second of two concurrent A→B 6000 transfers from 9000 sees 3000 and gets 422
  (SRS 4.3.2).
- **Business rejections are stored, failures are not.** A 404 or 422 rolls back to the savepoint
  and is then stored and committed like a 201, so a retry replays it. A 400 never reaches the
  service, and a 5xx rolls back the whole transaction, so neither leaves a record (FR-2.6).
- **Deposits** follow the same path through `DepositController` and `DepositService`. They lock
  the wallet and its currency's system funding account, and have no funds check, because a
  system account may go negative (FR-1.6, FR-1.7, BR-2).

### 7.2 Reversal (FR-4.2 to FR-4.4)

[Mermaid source](diagrams/sequence-reversal.mmd)

```mermaid
sequenceDiagram
    autonumber
    actor Admin
    participant Filter as AdminTokenFilter
    participant MVC as Spring MVC +<br/>IdempotencyKeyInterceptor
    participant Ctl as ReversalController
    participant Retry as RetryOnConcurrencyFailure
    participant Idem as IdempotencyService
    participant Svc as ReversalService
    participant Post as LedgerPostingService
    participant DB as PostgreSQL 17

    Admin->>Filter: POST /api/v1/transactions/{id}/reversals<br/>X-Admin-Token, Idempotency-Key: K, body with reason
    alt token missing, repeated, wrong or not configured (NFR-SEC-4)
        Filter-->>Admin: 401 ADMIN_TOKEN_INVALID (body never read, ADR-0011)
    end
    Filter->>MVC: continue the filter chain
    Note over MVC: Then in ADR-0010 §4 order: route and media types,<br/>the Idempotency-Key header, the path ID, the body
    alt header, path ID or reason invalid
        MVC-->>Admin: 400 (IDEMPOTENCY_KEY_* or VALIDATION_FAILED), no record
    end
    MVC->>Ctl: reverse(id, K, reason)
    Ctl->>Ctl: fingerprint = SHA-256(method, path, canonical body)
    Ctl->>Retry: run(unit of work)

    loop attempt 1 to 4 (ADR-0006 §4)
        Retry->>Idem: execute(K, fingerprint, action)
        Note over Idem,DB: Same as the transfer: BEGIN READ COMMITTED, pg_try_advisory_xact_lock,<br/>look up K, then 409 in progress, replay, 422 reused, or run the action
        Idem->>DB: SAVEPOINT
        Idem->>Svc: action.run()
        Svc->>DB: SELECT the original transaction and its entries
        alt no such transaction
            Svc-->>Idem: DomainException 404 TRANSACTION_NOT_FOUND
        else found
            Svc->>Post: post(PostingCommand: REVERSAL of id, every entry with its sign flipped, reason)
            Post->>DB: SELECT … FROM wallets WHERE id IN (every wallet in the original's entries)<br/>ORDER BY id FOR UPDATE
            Note over Post,DB: Includes the system funding account when reversing a deposit.<br/>Same lock order as transfers, so a reversal beside a transfer can't deadlock (FR-3.3)
            Post->>Post: under the lock, FR-4.3 (mutually exclusive):<br/>409 ALREADY_REVERSED or 422 CANNOT_REVERSE_REVERSAL
            Post->>Post: then FR-4.4: 422 INSUFFICIENT_FUNDS if a user wallet would go negative
            alt a business rule fails
                Post-->>Idem: DomainException (409 or 422)
            else all checks pass
                Post->>DB: chain heads, EntryHasher, as for the transfer (ADR-0008)
                Post->>DB: INSERT ledger_transactions (REVERSAL, reverses_transaction_id = id, description = reason)
                Post->>DB: INSERT the mirrored ledger_entries, UPDATE wallets SET balance_minor
                Post-->>Svc: LedgerTransaction
                Svc-->>Idem: 201 response
            end
        end
        opt INSERT violates UNIQUE (reverses_transaction_id) (backstop, NFR-DB-2)
            Note over Idem: Mapped to 409 ALREADY_REVERSED (ADR-0010)
        end
        Note over Idem,DB: On any 404, 409 or 422: ROLLBACK TO SAVEPOINT, which undoes partial writes<br/>and releases the wallet locks but keeps the key lock (ADR-0007 §3)
        Idem->>DB: INSERT idempotency_keys (K, fingerprint, status, content type, exact body)
        Idem->>DB: COMMIT
        Idem-->>Ctl: 201 Created, or the stored 404, 409 or 422
    end
    Note over Retry: 40001 or 40P01: retry after 10 to 50 ms. After 4 attempts: 503 CONCURRENCY_RETRY_EXHAUSTED
    Ctl-->>Admin: response
```

- **The admin token is checked before anything else** (FR-4.2, ADR-0011): a request without a
  valid token never reaches the key check, so it creates no record.
- **The original is read before locking**, because its entries name the wallets to lock. An
  unknown ID is 404 `TRANSACTION_NOT_FOUND`, stored like any other business rejection.
- **`ALREADY_REVERSED` is checked under the lock**, so a concurrent reversal that committed first
  is seen. If two reversals still race past it, `UNIQUE (reverses_transaction_id)` stops the
  second, which becomes 409 through the savepoint (FR-4.3, NFR-DB-2).
- **The two FR-4.3 checks can't both fail**: a `REVERSAL` is never reversed, so it can't already
  have a reversal. FR-4.4's funds check runs after them.

### 7.3 Reconciliation (FR-5)

[Mermaid source](diagrams/sequence-reconciliation.mmd)

```mermaid
sequenceDiagram
    autonumber
    actor Admin
    participant Filter as AdminTokenFilter
    participant Ctl as ReconciliationController
    participant Rec as ReconciliationService
    participant Q as ReconciliationQueries
    participant Chain as HashChainService
    participant Hash as EntryHasher
    participant DB as PostgreSQL 17

    Admin->>Filter: GET /api/v1/admin/reconciliation<br/>X-Admin-Token
    alt token missing, repeated, wrong or not configured (NFR-SEC-4)
        Filter-->>Admin: 401 ADMIN_TOKEN_INVALID (ADR-0011)
    end
    Filter->>Ctl: continue (route and media types checked by Spring MVC)
    Ctl->>Rec: reconcile()
    Rec->>DB: BEGIN ISOLATION LEVEL REPEATABLE READ, READ ONLY
    Note over Rec,DB: One snapshot for every check below, so transfers committing<br/>during the scan can't cause false discrepancies (FR-5.1). No locks, no writes.
    Rec->>Q: totals per currency
    Q->>DB: SELECT currency, sum of debits, sum of credits FROM ledger_entries GROUP BY currency
    Q-->>Rec: totals (FR-5.6), CURRENCY_NOT_ZERO where the sum isn't 0 (FR-5.2)
    Rec->>Q: unbalanced transactions
    Q->>DB: SELECT transaction_id, sum(amount_minor) … GROUP BY transaction_id HAVING the sum is not 0
    Q-->>Rec: UNBALANCED_TRANSACTION discrepancies (FR-5.3)
    Rec->>Q: wallets whose cached balance differs from their entries
    Q->>DB: SELECT wallets with balance_minor not equal to the sum of their entries
    Q-->>Rec: BALANCE_MISMATCH discrepancies (FR-5.4)
    Rec->>Q: counts of transactions, entries and wallets
    Q-->>Rec: counts (FR-5.6)
    loop for each wallet
        Rec->>Chain: verify(walletId)
        Chain->>DB: SELECT the wallet's entries joined to their transactions ORDER BY seq
        loop for each entry
            Chain->>Chain: seq must be 1, then previous + 1
            Chain->>Hash: hash(entry, transaction, stored previous hmac)
            Hash-->>Chain: recomputed hmac
            Chain->>Chain: MessageDigest.isEqual(recomputed, stored)
        end
        Chain-->>Rec: HASH_CHAIN_BROKEN for each bad entry, at most once each (FR-5.5, ADR-0008 §4)
    end
    Rec->>DB: COMMIT (read only)
    Rec->>Rec: status = BALANCED if no discrepancies, else DISCREPANCY.<br/>checkedAt from Clock
    Rec-->>Ctl: report
    Ctl-->>Admin: 200 report: status, checkedAt, counts, totals, discrepancies (FR-5.6)
```

- **One read-only snapshot** (REPEATABLE READ, READ ONLY) for every check, so concurrent
  transfers can't produce false discrepancies, and the scan takes no wallet locks (FR-5.1).
- **No idempotency key and no retry wrapper:** it is a `GET` and writes nothing.
- **Hash chains** are verified with the stored previous `hmac`, so one tampered entry gives one
  `HASH_CHAIN_BROKEN`, not a cascade (ADR-0008 §4).
