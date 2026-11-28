package com.ledgerwallet.domain;

/**
 * The kinds of problem a reconciliation run can report (FR-5.6, ADR-0010 §5). The names are the
 * published {@code discrepancies[].type} values.
 */
public enum DiscrepancyType {
  /** A currency's entries don't sum to zero (FR-5.2). The id is the currency code. */
  CURRENCY_NOT_ZERO,
  /** A transaction's entries don't sum to zero (FR-5.3). The id is the transaction ID. */
  UNBALANCED_TRANSACTION,
  /** A wallet's cached balance differs from the sum of its entries (FR-5.4). The id is its ID. */
  BALANCE_MISMATCH,
  /** An entry's hash chain check failed (FR-5.5, ADR-0008 §4). The id is the entry ID. */
  HASH_CHAIN_BROKEN
}
