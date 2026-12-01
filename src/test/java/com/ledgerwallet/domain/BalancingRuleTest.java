package com.ledgerwallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** NFR-INT-1: entries sum to zero for each currency. */
class BalancingRuleTest {

  @Test
  void balancesPerCurrency() {
    assertThat(
            BalancingRule.isBalanced(
                List.of(
                    Money.ofMinor(-100, "INR"),
                    Money.ofMinor(100, "INR"),
                    Money.ofMinor(-7, "USD"),
                    Money.ofMinor(7, "USD"))))
        .isTrue();
  }

  /** One currency's surplus can't hide another's deficit. */
  @Test
  void doesNotNetAcrossCurrencies() {
    assertThat(
            BalancingRule.isBalanced(
                List.of(Money.ofMinor(-100, "INR"), Money.ofMinor(100, "USD"))))
        .isFalse();
    assertThatThrownBy(() ->
            BalancingRule.requireBalanced(
                List.of(Money.ofMinor(-100, "INR"), Money.ofMinor(100, "USD"))))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
