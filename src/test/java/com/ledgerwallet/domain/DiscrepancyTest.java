package com.ledgerwallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Reconciliation discrepancies follow FR-5.6 and ADR-0010 §5. */
class DiscrepancyTest {

  /** FR-5.4: a balance mismatch reports the entries' sum as expected and the cache as actual. */
  @Test
  void balanceMismatchCarriesAmounts() {
    UUID wallet = UUID.randomUUID();
    Discrepancy d = Discrepancy.balanceMismatch(wallet, 3_000, 2_500);

    assertThat(d.type()).isEqualTo(DiscrepancyType.BALANCE_MISMATCH);
    assertThat(d.id()).isEqualTo(wallet.toString());
    assertThat(d.expectedMinor()).isEqualTo(3_000);
    assertThat(d.actualMinor()).isEqualTo(2_500);
    assertThat(d.expected()).isNull();
  }

  /** FR-5.2, FR-5.3: zero-sum checks expect 0. */
  @Test
  void zeroSumChecksExpectZero() {
    assertThat(Discrepancy.currencyNotZero("INR", 7).expectedMinor()).isZero();
    assertThat(Discrepancy.unbalancedTransaction(UUID.randomUUID(), -4).actualMinor())
        .isEqualTo(-4);
  }

  /** FR-5.5, ADR-0008 §4: a broken chain carries hashes, not amounts. */
  @Test
  void hashChainBrokenCarriesHashesOnly() {
    Discrepancy d = Discrepancy.hashChainBroken(UUID.randomUUID(), "ab", "cd");

    assertThat(d.expected()).isEqualTo("ab");
    assertThat(d.actual()).isEqualTo("cd");
    assertThat(d.expectedMinor()).isNull();
    assertThatThrownBy(
            () -> new Discrepancy(DiscrepancyType.HASH_CHAIN_BROKEN, "x", 0L, 0L, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new Discrepancy(DiscrepancyType.BALANCE_MISMATCH, "x", null, null, "a", "b"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
