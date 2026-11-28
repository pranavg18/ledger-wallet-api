# Architecture and Design

> **Status:** preliminary outline from Stage 1. The full design (ER diagram, sequence diagrams,
> provider interfaces) is the Stage 2 deliverable (SE-2, tasks T2.2, T2.6, T2.10 and T2.13 in
> `IMPLEMENTATION_PLAN.md`). Diagrams are written in Mermaid so that they render on GitHub and in
> Obsidian, and source copies live in `diagrams/`.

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

[ADR-0013](adr/0013-local-release-and-demo.md) proposes the same single-machine setup
for release 1.0 and the course demo (TBD-3).
