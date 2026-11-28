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

```mermaid
flowchart TB
    subgraph api["api (HTTP)"]
        C1[UserController / WalletController]
        C2[TransferController / DepositController]
        C3[ReversalController]
        C4[AdminReconciliationController]
        EH[ProblemDetails exception handler]
    end
    subgraph service["service (transaction boundaries)"]
        S1[WalletService]
        S2[TransferService]
        S3[IdempotencyService]
        S4[ReversalService]
        S5[ReconciliationService]
        R[RetryOnConcurrencyFailure]
    end
    subgraph domain["domain (pure)"]
        D1[Money]
        D2[LedgerTransaction / Entry]
        D3[BalancingRule]
    end
    subgraph repository["repository (provider interfaces + PostgreSQL impl)"]
        P1[WalletRepository]
        P2[LedgerRepository]
        P3[IdempotencyRepository]
        P4[Clock / IdGenerator]
    end
    api --> service --> domain
    service --> repository
    repository --> DB[(PostgreSQL)]
```

## 3. Key design questions for Stage 2 (become ADRs)

| Question | Leading option | ADR |
|---|---|---|
| Ledger schema and sign convention | `ledger_transactions` + `ledger_entries` with signed `amount_minor`; cached `wallets.balance_minor` | 0005 |
| Concurrency | `SELECT … FOR UPDATE` on both wallets ordered by id, READ COMMITTED, retry on 40P01/40001 | 0006 |
| Idempotency | `idempotency_keys` row inserted in the same transaction; SHA-256 fingerprint; 24 h retention | 0007 |
| Immutability | `BEFORE UPDATE OR DELETE` row triggers and a `BEFORE TRUNCATE` trigger raising an exception; per-wallet HMAC hash chain (FR-4.6) | 0008 |
| Data access | `JdbcClient` (explicit SQL, visible locks) vs. JPA | 0009 |

## 4. Transfer flow (draft)

```mermaid
sequenceDiagram
    participant Client
    participant API as TransferController
    participant Svc as TransferService (@Transactional)
    participant DB as PostgreSQL
    Client->>API: POST /transfers (Idempotency-Key: K)
    API->>Svc: transfer(cmd, K)
    Svc->>DB: INSERT idempotency_keys(K, hash) — conflict? replay / 409 / 422
    Svc->>DB: SELECT wallets WHERE id IN (src,dst) ORDER BY id FOR UPDATE
    Svc->>Svc: check currency, funds (domain rules)
    Svc->>DB: INSERT ledger_transaction + 2 entries (sum = 0)
    Svc->>DB: UPDATE wallets SET balance_minor = …
    Svc->>DB: UPDATE idempotency_keys SET response = …
    Svc-->>API: Transaction
    Note over Svc,DB: COMMIT: all or nothing
    API-->>Client: 201 Created
```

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
        api -->|"JDBC to localhost:5432"| localDb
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
