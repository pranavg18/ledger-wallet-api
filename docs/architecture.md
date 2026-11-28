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
