package com.ledgerwallet.repository;

import com.ledgerwallet.domain.Wallet;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Access to {@code wallets}, including the per-currency system funding accounts (FR-1.2, FR-1.7).
 *
 * <p>{@link #lockForPosting} is the only method that locks wallet rows, and {@link #updateBalance}
 * only runs on rows it locked. That keeps the lock order global, so concurrent postings can't
 * deadlock (FR-3.3, ADR-0006 §2).
 */
public interface WalletRepository {

  /**
   * Inserts a new user wallet with a zero balance (FR-1.3).
   *
   * @throws com.ledgerwallet.domain.DomainException {@code WALLET_ALREADY_EXISTS} when {@code
   *     wallets_user_currency_key} rejects a second wallet in the same currency (FR-1.2, ADR-0010)
   */
  void insert(Wallet wallet);

  /**
   * Creates the system funding account for {@code currency} unless it already exists ({@code INSERT
   * … ON CONFLICT DO NOTHING}), so startup is safe to repeat and to run on two instances (FR-1.7).
   *
   * @return true if this call created it
   */
  boolean insertSystemAccountIfAbsent(UUID id, Currency currency, Instant createdAt);

  /**
   * Returns the wallet with this ID, without a lock. System accounts are returned too; callers that
   * serve a client treat one as not found (FR-1.7).
   */
  Optional<Wallet> findById(UUID id);

  /**
   * Returns the system funding account of {@code currency}, if it exists (FR-1.7). A deposit posts
   * against it, and the startup initializer guarantees one per supported currency.
   */
  Optional<Wallet> findSystemAccount(Currency currency);

  /**
   * Locks every given wallet in one statement and returns its current row (ADR-0006 §2):
   *
   * <pre>{@code
   * SELECT id, user_id, currency, balance_minor, created_at FROM wallets
   * WHERE id IN (:walletIds) ORDER BY id FOR UPDATE
   * }</pre>
   *
   * <p>PostgreSQL sorts before it locks, so every transaction takes the locks in the same {@code
   * uuid} order. IDs are never sorted in Java, whose {@code UUID.compareTo} disagrees with
   * PostgreSQL's order (ADR-0005). Must run inside the caller's transaction, once per transaction.
   *
   * @param walletIds every wallet the posting touches
   * @return the locked wallets in PostgreSQL's {@code uuid} order; an unknown ID is simply missing
   */
  List<Wallet> lockForPosting(Set<UUID> walletIds);

  /**
   * Sets a wallet's cached balance (NFR-INT-4). Only for a wallet locked by {@link #lockForPosting}
   * in the same transaction. The column-level grant allows no other wallet update (ADR-0008 §2).
   *
   * @param balanceMinor the new balance; the database {@code CHECK} rejects a negative user balance
   *     as a backstop (NFR-INT-5)
   */
  void updateBalance(UUID walletId, long balanceMinor);
}
