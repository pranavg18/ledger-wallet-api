package com.ledgerwallet.domain;

import java.time.Instant;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

/**
 * A wallet in one currency, or a currency's system funding account (FR-1.2, FR-1.7, A-2).
 *
 * <p>{@code balance} is the cached {@code balance_minor} (NFR-INT-4). It changes only through
 * {@link #apply(Money)} while the posting engine holds the wallet's row lock (ADR-0006 §2).
 *
 * @param id UUID v4 from {@code IdGenerator} (ADR-0005 §5)
 * @param userId the owner, or {@code null} for a system funding account (FR-1.7)
 * @param balance the cached balance, in the wallet's currency
 * @param createdAt from {@code Clock}, truncated to microseconds
 */
public record Wallet(UUID id, UUID userId, Money balance, Instant createdAt) {

  public Wallet {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(balance, "balance");
    Objects.requireNonNull(createdAt, "createdAt");
    if (userId != null && balance.isNegative()) {
      throw new IllegalArgumentException("a user wallet's balance can't be negative (NFR-INT-5)");
    }
  }

  /** Returns the wallet's currency, which never changes (A-2). */
  public Currency currency() {
    return balance.currency();
  }

  /** Returns whether this is a currency's system funding account (FR-1.7). */
  public boolean isSystemAccount() {
    return userId == null;
  }

  /**
   * Returns this wallet with {@code amount} added to its balance.
   *
   * <p>A system account may go negative, because every deposit debits it (BR-2). A user wallet may
   * not (NFR-INT-5): that is {@code INSUFFICIENT_FUNDS} for a transfer's source (FR-2.9) and for a
   * reversal that would take back money already spent (FR-4.4).
   *
   * @param amount signed: negative takes money out
   * @throws DomainException {@link ErrorCode#INSUFFICIENT_FUNDS} if a user wallet would go negative
   * @throws IllegalArgumentException if {@code amount} is in another currency; the posting engine
   *     reports {@code CURRENCY_MISMATCH} before it gets here
   * @throws ArithmeticException if the balance overflows a {@code long} (NFR-SEC-2, a 500)
   */
  public Wallet apply(Money amount) {
    Money newBalance = balance.plus(amount);
    if (!isSystemAccount() && newBalance.isNegative()) {
      throw new DomainException(
          ErrorCode.INSUFFICIENT_FUNDS,
          "The operation would make a user wallet's balance negative.");
    }
    return new Wallet(id, userId, newBalance, createdAt);
  }
}
