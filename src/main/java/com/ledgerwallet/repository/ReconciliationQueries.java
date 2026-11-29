package com.ledgerwallet.repository;

import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.domain.EntryHashInput;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The read-only aggregate queries behind a reconciliation report (FR-5.2 to FR-5.6).
 *
 * <p>Every method must run inside the caller's single read-only REPEATABLE READ transaction, so all
 * checks of one report see the same snapshot (FR-5.1). None takes a lock or writes. Sums are
 * computed in SQL and returned as {@code long} minor units (ADR-0004).
 */
public interface ReconciliationQueries {

  /**
   * Debit and credit totals of one currency, both non-negative (FR-5.6). The currency balances when
   * they are equal (FR-5.2).
   *
   * @param currency ISO 4217 code
   * @param debitsMinor sum of the absolute values of the negative entries
   * @param creditsMinor sum of the positive entries
   */
  record CurrencyTotal(String currency, long debitsMinor, long creditsMinor) {}

  /** Row counts for the report (FR-5.6). */
  record LedgerCounts(long transactions, long entries, long wallets) {}

  /**
   * One stored entry of a chain, as the walk reads it.
   *
   * @param input the fields the HMAC covers, read back from the database
   * @param storedHmac the {@code ledger_entries.hmac} value, 32 bytes
   */
  record StoredChainEntry(EntryHashInput input, byte[] storedHmac) {}

  /** Returns the totals of every currency that has entries. */
  List<CurrencyTotal> currencyTotals();

  /**
   * Returns one {@code UNBALANCED_TRANSACTION} discrepancy per transaction whose entries don't sum
   * to zero in some currency. A transaction unbalanced in several currencies appears once, with the
   * signed sum of its first unbalanced currency in code order (NFR-INT-1, FR-5.3).
   */
  List<Discrepancy> unbalancedTransactions();

  /** Returns a {@code BALANCE_MISMATCH} discrepancy per wallet whose cached balance is wrong. */
  List<Discrepancy> balanceMismatches();

  /** Returns the number of transactions, entries and wallets. */
  LedgerCounts counts();

  /** Returns every wallet ID, system accounts included, for the chain walks. */
  List<UUID> walletIds();

  /** Returns the wallet's entries joined to their transactions, ordered by {@code seq}. */
  List<StoredChainEntry> chainEntries(UUID walletId);

  /**
   * Streams every entry of every wallet, system accounts included, joined to its transaction, in
   * {@code (wallet_id, seq)} order (FR-5.5). It is one query whatever the number of wallets, read
   * in batches, so a full reconciliation's cost doesn't grow with the wallet count (NFR-PERF-2) and
   * memory stays flat. Each wallet's entries arrive together, in {@code seq} order.
   */
  void forEachChainEntry(Consumer<StoredChainEntry> action);
}
