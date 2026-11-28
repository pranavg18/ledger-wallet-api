package com.ledgerwallet.domain;

import java.util.Collection;
import java.util.Currency;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * NFR-INT-1: the amounts of one ledger transaction sum to zero for each currency.
 *
 * <p>Checked before anything is written, by {@link PostingCommand} and {@link LedgerTransaction},
 * so an unbalanced transaction can't be built. Reconciliation checks the stored ledger again
 * (FR-5.2).
 */
public final class BalancingRule {

  private BalancingRule() {}

  /**
   * Returns whether {@code amounts} sum to zero in every currency. The sums are overflow-checked
   * (NFR-SEC-2).
   *
   * @throws ArithmeticException if a currency's sum overflows a {@code long}
   */
  public static boolean isBalanced(Collection<Money> amounts) {
    Objects.requireNonNull(amounts, "amounts");
    Map<Currency, Money> sums = new HashMap<>();
    for (Money amount : amounts) {
      Objects.requireNonNull(amount, "amount");
      sums.merge(amount.currency(), amount, Money::plus);
    }
    return sums.values().stream().allMatch(sum -> sum.minorUnits() == 0);
  }

  /**
   * Throws if {@code amounts} don't sum to zero in every currency.
   *
   * @throws IllegalArgumentException if they don't balance, which is a bug in the caller, never a
   *     client error
   */
  public static void requireBalanced(Collection<Money> amounts) {
    if (!isBalanced(amounts)) {
      throw new IllegalArgumentException("entries must sum to zero per currency (NFR-INT-1)");
    }
  }
}
