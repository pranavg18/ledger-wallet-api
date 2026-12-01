package com.ledgerwallet.repository;

import java.util.UUID;

/**
 * New primary keys, behind an interface so tests can use fixed IDs (SE-6, C-4).
 *
 * <p>ADR-0005 §5: {@code users} and {@code wallets} use UUID v4; {@code ledger_transactions} and
 * {@code ledger_entries} use UUID v7, whose time-ordered keys keep the append-only tables' indexes
 * compact. The database never generates IDs.
 */
public interface IdGenerator {

  /** Returns a random UUID v4 (RFC 9562 §5.4), for users and wallets. */
  UUID newV4();

  /**
   * Returns a UUID v7 (RFC 9562 §5.7): a 48-bit Unix-millisecond timestamp, then random bits. For
   * ledger transactions and entries. Never used to order anything; the ledger is ordered by {@code
   * seq} (ADR-0005 §4).
   */
  UUID newV7();
}
