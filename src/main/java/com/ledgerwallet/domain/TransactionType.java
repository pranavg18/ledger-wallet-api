package com.ledgerwallet.domain;

/**
 * The kind of a ledger transaction (FR-4.5). The names are stored in {@code
 * ledger_transactions.type}, covered by the FR-4.6 HMAC and published in the API, so they must not
 * change.
 */
public enum TransactionType {
  /** Funds a user wallet from its currency's system funding account (FR-1.6). */
  DEPOSIT,
  /** Moves money between two user wallets (FR-2). */
  TRANSFER,
  /** Posts the original transaction's entries with their signs flipped (FR-4.2). */
  REVERSAL
}
