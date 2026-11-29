package com.ledgerwallet.domain;

/**
 * What went wrong in a service or repository, as a stable identifier with no HTTP details.
 *
 * <p>These are the 14 service-facing codes of the ADR-0010 catalogue. They hold no status, title or
 * URI, so {@code service} and {@code repository} never depend on {@code api} (NFR-MNT-1). The
 * {@code api} layer maps each one to its RFC 9457 problem through {@code ProblemType.of}. The names
 * are the published {@code code} strings and must not change (NFR-USE-1).
 */
public enum ErrorCode {
  /**
   * Invalid input that has no code of its own, e.g. an unsupported currency (NFR-USE-1, FR-1.2).
   */
  VALIDATION_FAILED,
  /** No user with the given ID (FR-1.2). */
  USER_NOT_FOUND,
  /** No wallet with the given ID, or a system account named by the client (FR-1.7, FR-2.9). */
  WALLET_NOT_FOUND,
  /** No transaction with the given ID (FR-4.2, FR-4.7). */
  TRANSACTION_NOT_FOUND,
  /** The email already belongs to a user, ignoring case (FR-1.1). */
  EMAIL_ALREADY_EXISTS,
  /** The user already has a wallet in this currency (FR-1.2). */
  WALLET_ALREADY_EXISTS,
  /** The transaction already has a reversal (FR-4.3). */
  ALREADY_REVERSED,
  /** Another request with the same idempotency key is still running (FR-2.5). */
  IDEMPOTENCY_REQUEST_IN_PROGRESS,
  /** A transfer names the same wallet as source and destination (FR-2.9). */
  SAME_WALLET,
  /** The request currency differs from a wallet's currency (FR-1.6, FR-2.9). */
  CURRENCY_MISMATCH,
  /** A user wallet would go negative (FR-2.9, FR-4.4, BR-2). */
  INSUFFICIENT_FUNDS,
  /** The transaction to reverse is itself a reversal (FR-4.3). */
  CANNOT_REVERSE_REVERSAL,
  /** The idempotency key was already used with a different request (FR-2.4). */
  IDEMPOTENCY_KEY_REUSED,
  /** Serialization failures or deadlocks persisted through every retry (FR-3.4, ADR-0006 §4). */
  CONCURRENCY_RETRY_EXHAUSTED
}
