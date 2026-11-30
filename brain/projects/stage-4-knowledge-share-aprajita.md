---
type: project
created: 2026-12-01
author: claude-code
tags: [stage-4, knowledge-share, walkthrough, ledger, posting-engine, deposits]
requirements: [FR-1, FR-1.1, FR-1.2, FR-1.3, FR-1.4, FR-1.5, FR-1.6, FR-1.7, FR-4.1, FR-4.5, FR-4.7, NFR-INT-1, NFR-INT-4, NFR-INT-5, NFR-PERF-3, FR-3.3, FR-3.4]
---

# Stage 4 knowledge share: Aprajita's area (T4.3, T4.4, T4.1)

**TL;DR:** Aprajita owns the ledger core: the schema and its immutability, the posting engine,
users, wallets and system accounts, deposits and transaction reads, and the provider interfaces.
This note is the FR-1 requirement walkthrough (T4.3), the outline for presenting the area (T4.4)
and the script for the FR-1 and FR-4.1 demo segment (T4.1). Anyone on the team should be able to
explain these pieces from it.

## T4.3: FR-1 from brain note to tests

FR-1 asks for users with one wallet per currency, where "every balance shall be backed by
double-entry ledger entries". Start at the FR-1 rows of the
[traceability matrix](../../docs/traceability.md): each links the brain note, ADR-0005 and the
tests below.

### 1. The idea: [[double-entry-bookkeeping]]

Three points from the note decide the design:
- a transaction is two or more entries that **sum to zero per currency**, so money is never
  created by accident;
- a balance **is** the sum of a wallet's entries, and a stored balance is only a cache that must be
  written in the same database transaction;
- money has to come from somewhere: a deposit debits a **system account**, which may go negative,
  and credits the user wallet, which may not.

### 2. The decision: [ADR-0005](../../docs/adr/0005-ledger-schema-and-sign-convention.md)

- **§1 sign convention.** `amount_minor` is signed from the holder's view: negative leaves the
  account, positive arrives, never zero. A deposit of `a` is system account `-a`, wallet `+a`.
- **§2 tables.** Six tables, every timestamp from `Clock` and every ID from `IdGenerator` in
  Java, never from the database.
- **§3 sequence numbers.** Each entry gets the wallet's next `seq`, inside the posting
  transaction, after the wallet row is locked.
- **§4 statement cursor.** Entries come back by `seq DESC`, and the cursor is the last `seq`
  ([[keyset-pagination-opaque-cursors]]).
- **§5 primary keys.** UUID v7 for transactions and entries, v4 for users and wallets
  ([[uuid-v4-v7-sequential-ids]]).

### 3. The code, following one deposit (FR-1.6)

1. **`api/DepositController`.** `@Valid DepositRequest` rejects bad input with 400. The
   `Idempotency-Key` interceptor has already run. The controller hands the work to
   `RetryOnConcurrencyFailure` around `IdempotencyService.execute` (FR-3.4, FR-2), and returns
   through `MoneyMovementResponse`.
2. **`service/DepositService`.** It checks the code is ISO 4217 (else 400), finds that currency's
   system account (FR-1.7) and builds `PostingCommand.deposit(system, wallet, amount, …)`: the
   system leg `-a` and the wallet leg `+a`. A request naming the system account itself is 404.
3. **`service/DefaultLedgerPostingService`**, the one writer of the ledger:
   - locks every wallet in one statement, `… ORDER BY id FOR UPDATE`, so concurrent postings
     always lock in the same order (FR-3.3);
   - checks under the lock in the ADR-0006 §3 order: wallet exists (404), currency matches (422),
     the FR-4.3 reversal checks, then funds (`Wallet.apply`, 422 `INSUFFICIENT_FUNDS`);
   - gives each entry the wallet's next `seq` and HMAC over the previous one (FR-4.6);
   - inserts the transaction and entries, and updates the cached balances, all in the caller's
     transaction (NFR-INT-4).
4. **The database ([V1 migration](../../src/main/resources/db/migration/V1__create_ledger_schema.sql))**
   backs every rule the code checks:
   - `wallets_user_currency_key UNIQUE NULLS NOT DISTINCT (user_id, currency)`: one wallet per
     user and currency, and one system account (`user_id IS NULL`) per currency (FR-1.2, FR-1.7);
   - `wallets_balance_check`: only system accounts may go negative (NFR-INT-5);
   - `ledger_entries_wallet_currency_fkey` on `(wallet_id, currency)`: an entry's currency is its
     wallet's;
   - `ledger_entries_amount_check` (`<> 0`) and `ledger_entries_wallet_seq_key`;
   - append-only triggers, `ENABLE ALWAYS`, and a runtime role that doesn't own the tables
     (FR-4.1, ADR-0008).
5. **Reading it back:** `GET /wallets/{id}` returns the cached balance by one index lookup, never a
   scan of the ledger (FR-1.4, NFR-PERF-3, [[explain-plans-in-integration-tests]]).
   `GET /transactions/{id}` returns both entries and marks the system side `systemAccount: true`
   (FR-4.7).

### 4. The tests

| Requirement | Test that proves it |
|---|---|
| FR-1.1 user, email rules | `UsersAndWalletsE2eIT` `createsAUserAndRejectsTheSameEmailInAnotherCase`, `rejectsInvalidUserInput`; `LedgerConstraintsIT` `emailIsUniqueIgnoringCase` |
| FR-1.2 one wallet per currency | `UsersAndWalletsE2eIT` `createsAndReadsAWallet`, `rejectsBadWalletRequests`; `UserAndWalletServiceTest` `checksTheCurrencyBeforeTheUser` |
| FR-1.3 balance starts at 0 | `UserAndWalletServiceTest` `createsAZeroBalanceWallet`; `UsersAndWalletsE2eIT` `createsAndReadsAWallet` |
| FR-1.4 read a wallet | `UsersAndWalletsE2eIT` `createsAndReadsAWallet`; `JdbcRepositoriesIT` `theBalanceReadIsAnIndexLookupThatNeverReadsTheLedger` |
| FR-1.5 statement paging | `JdbcRepositoriesIT` `pagesAStatementBySeq`; `UserAndWalletServiceTest` `noCursorWhenTheLastPageIsExactlyFull`; `DepositsE2eIT` `pagesAStatementOfPostedDeposits` |
| FR-1.6 deposits | `DepositsE2eIT` `depositsOnceAndReplaysTheSameResponse`, `rejectsBadDepositsInTheSrsOrder`; `DepositRetryE2eIT` |
| FR-1.7 system accounts | `UsersAndWalletsE2eIT` `hidesSystemAccounts`; `LedgerConstraintsIT` `oneSystemAccountPerCurrency`, `onlySystemAccountsMayGoNegative`; `TransactionsE2eIT` `returnsADepositWithItsSystemSideMarked` |
| FR-1 "backed by entries" | `LedgerIntegrityIT` (400 seeded postings; every cached balance equals the model, reconciliation `BALANCED`); `PostingEngineIT` `balancesMatchTheirEntries` |

## T4.1: the FR-1 and FR-4.1 demo segment

From [the demo script](../../docs/demo.md), in Bruno against the release candidate. Use INR minor
units, and keep both wallet IDs for Rudra's transfer.

1. `users-and-wallets/Create user`, then `Create INR wallet`, for the destination user. Note the
   wallet ID.
2. The same two requests again for the source user, so `walletId` now holds the source wallet.
3. `Get wallet`: `balanceMinor` is `0` (FR-1.3, FR-1.4).
4. `deposits/Deposit`: 201, `type` `DEPOSIT`, two entries (FR-1.6). Then `Replay deposit`: 201,
   `Idempotent-Replayed: true`, the same transaction ID.
5. `Get wallet`: `10000`, not `20000`, so the replay posted nothing.
6. `List entries`: one entry of `+10000` (FR-1.5).
7. `transactions-and-reversals/Get transaction`: the wallet's `+10000` and the system account's
   `-10000` with `systemAccount: true`; they sum to zero (FR-4.7, NFR-INT-1).
8. **Walkthrough:** open the FR-1 row of the traceability matrix and follow it as in T4.3.
9. **Immutability (FR-4.1):** show `LedgerImmutabilityIT`. `applicationCannotChangeAppendOnlyTables`,
   `applicationCannotDisableTriggers`, `triggersRejectUpdateAndDeleteForOwner` and
   `applicationMayUpdateOnlyTheCachedBalance` prove that even the owner can't edit or delete an
   entry, and that the app's role can change only a wallet's cached balance.

## T4.4: the five pieces

| Piece | What it guarantees | Decided in | Main code | Tests that prove it |
|---|---|---|---|---|
| Schema and immutability | Six tables, every NFR-DB-2 constraint, append-only ledger even for the owner, runtime role without ownership (FR-4.1, NFR-INT-3, NFR-INT-5) | ADR-0005, ADR-0008 | `V1__create_ledger_schema.sql`, `docker/postgres-init/01-create-roles.sql` | `LedgerConstraintsIT`, `LedgerImmutabilityIT` |
| Posting engine | One ordered lock, the checks under it in SRS order, entries and cached balances written together, HMAC chained (NFR-INT-1, NFR-INT-4, FR-3.3, FR-4.6) | ADR-0006 §3 | `service/DefaultLedgerPostingService`, `domain/PostingCommand`, `domain/Wallet`, `domain/BalancingRule` | `DefaultLedgerPostingServiceTest`, `PostingEngineIT`, `LedgerIntegrityIT` |
| Users, wallets, system accounts | Email and currency rules, one wallet per currency, hidden system accounts created at startup, cached balance reads, cursor statements (FR-1.1 to FR-1.5, FR-1.7) | ADR-0005 | `service/UserService`, `service/WalletService`, `service/SystemAccountInitializer`, `api/UserController`, `api/WalletController`, `api/StatementCursor` | `UsersAndWalletsE2eIT`, `JdbcRepositoriesIT`, `UserAndWalletServiceTest` |
| Deposits and transaction reads | Idempotent, retried deposits; transactions read with the system side marked (FR-1.6, FR-4.7, FR-3.4) | ADR-0005, 0006, 0007 | `api/DepositController`, `service/DepositService`, `service/TransactionService`, `api/TransactionController` | `DepositsE2eIT`, `DepositRetryE2eIT`, `TransactionsE2eIT` |
| Provider interfaces | Clock, IDs and storage behind interfaces, so services run on fakes (C-4, SE-6) | Interface freeze (#98) | `repository/Clock`, `repository/IdGenerator`, the three repository interfaces, `fakes/` in tests | `DefaultLedgerPostingServiceTest`, `UserAndWalletServiceTest`, `ArchitectureTest` |

## Questions to be ready for

- **Why signed amounts instead of debit and credit columns?** One column with one rule (`<> 0`, sum
  to zero) is simpler to check in SQL and in code. ADR-0005 §1 explains the choice, and the SRS
  glossary (Appendix A) defines the terms.
- **If the balance is the sum of entries, why store it?** Reading a wallet would otherwise scan its
  whole history. The cached balance is updated in the same transaction as the entries, and
  reconciliation checks they agree (FR-5.4).
- **Why can a system account go negative?** It stands for money that came from outside. Its
  balance is minus everything deposited in that currency, which `LedgerIntegrityIT` asserts.
- **Why lock in ID order?** Two transfers in opposite directions would otherwise each hold one row
  and wait for the other. `PostingEngineIT` `oppositeTransfersDontDeadlock` runs that case.
- **Why are the reversal checks under the lock?** Two concurrent reversals could both see "not yet
  reversed" before either writes. Under the lock the second one sees the first (ADR-0006 §3), and
  the `ledger_transactions_reverses_key` constraint is the backstop.
- **What stops someone editing the ledger directly?** The app's role has no `UPDATE`, `DELETE` or
  `TRUNCATE` on the ledger tables and can't disable the triggers, and the triggers reject those
  statements even for the owner (`LedgerImmutabilityIT`).

## Related

- [[ledger-domain]]
- [[ai-session-2026-11-30-aprajita-stage-3-ledger]]: how this work was built
- [[stage-4-knowledge-share-pranav]]: the same outline for Pranav's area
