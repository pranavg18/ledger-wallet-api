package com.ledgerwallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Balance rules applied under the wallet lock (NFR-INT-5, BR-2, FR-2.9, FR-4.4). */
class WalletTest {

  private static final Instant AT = Instant.parse("2026-11-29T10:15:30Z");

  /** FR-2.9: a user wallet can spend down to exactly zero. */
  @Test
  void userWalletMaySpendItsWholeBalance() {
    Wallet wallet = userWallet(1_000);

    assertThat(wallet.apply(Money.ofMinor(-1_000, "INR")).balance())
        .isEqualTo(Money.ofMinor(0, "INR"));
  }

  /** FR-2.9, FR-4.4, NFR-INT-5: but never below zero. */
  @Test
  void userWalletNeverGoesNegative() {
    Wallet wallet = userWallet(1_000);

    assertThatThrownBy(() -> wallet.apply(Money.ofMinor(-1_001, "INR")))
        .isInstanceOfSatisfying(
            DomainException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS));
  }

  /** BR-2, FR-1.7: a system funding account goes negative with every deposit. */
  @Test
  void systemAccountMayGoNegative() {
    Wallet system = new Wallet(UUID.randomUUID(), null, Money.ofMinor(0, "INR"), AT);

    assertThat(system.isSystemAccount()).isTrue();
    assertThat(system.apply(Money.ofMinor(-10_000, "INR")).balance().minorUnits())
        .isEqualTo(-10_000);
  }

  /** NFR-SEC-2: balance overflow aborts instead of wrapping around. */
  @Test
  void balanceOverflowIsAnError() {
    Wallet wallet = userWallet(Long.MAX_VALUE);

    assertThatThrownBy(() -> wallet.apply(Money.ofMinor(1, "INR")))
        .isInstanceOf(ArithmeticException.class);
  }

  private static Wallet userWallet(long balance) {
    return new Wallet(UUID.randomUUID(), UUID.randomUUID(), Money.ofMinor(balance, "INR"), AT);
  }
}
