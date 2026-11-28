package com.ledgerwallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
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

  /** FR-5.5, ADR-0008 §4: a broken chain carries two real-sized hashes, not amounts. */
  @Test
  void hashChainBrokenCarriesHashesOnly() {
    Discrepancy d = Discrepancy.hashChainBroken(UUID.randomUUID(), RECOMPUTED, STORED);

    assertThat(d.expected()).isEqualTo(RECOMPUTED).hasSize(64);
    assertThat(d.actual()).isEqualTo(STORED).hasSize(64);
    assertThat(d.expectedMinor()).isNull();
    assertThatThrownBy(
            () -> new Discrepancy(DiscrepancyType.HASH_CHAIN_BROKEN, "x", 0L, 0L, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new Discrepancy(DiscrepancyType.BALANCE_MISMATCH, "x", null, null, RECOMPUTED, STORED))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** ADR-0010 §5: hashes must be exactly 64 lowercase hex characters. */
  @Test
  void rejectsHashesThatAreNotSixtyFourLowercaseHexCharacters() {
    UUID entry = UUID.randomUUID();

    assertThatThrownBy(() -> Discrepancy.hashChainBroken(entry, "ab", STORED))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> Discrepancy.hashChainBroken(entry, RECOMPUTED.toUpperCase(Locale.ROOT), STORED))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Discrepancy.hashChainBroken(entry, RECOMPUTED, STORED + "00"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static final String RECOMPUTED = HexFormat.of().formatHex(filled((byte) 0xab));
  private static final String STORED = HexFormat.of().formatHex(filled((byte) 0x0c));

  private static byte[] filled(byte value) {
    byte[] hash = new byte[EntryHasher.HASH_LENGTH];
    Arrays.fill(hash, value);
    return hash;
  }
}
