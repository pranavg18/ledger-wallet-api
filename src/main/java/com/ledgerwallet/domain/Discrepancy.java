package com.ledgerwallet.domain;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One problem found by reconciliation, in the FR-5.6 shape "(type, id, expected, actual)".
 *
 * <p>Money discrepancies carry {@code expectedMinor} and {@code actualMinor}. {@link
 * DiscrepancyType#HASH_CHAIN_BROKEN} carries the recomputed and stored HMACs in {@code expected}
 * and {@code actual} instead, each exactly 64 lowercase hex characters, which this record enforces
 * (ADR-0008 §4, ADR-0010 §5). Use the factory methods, which set the right pair.
 *
 * @param type what kind of problem
 * @param id the currency, transaction, wallet or entry it concerns
 * @param expectedMinor the correct amount, for money discrepancies only
 * @param actualMinor the amount found, for money discrepancies only
 * @param expected the recomputed hash, for {@code HASH_CHAIN_BROKEN} only
 * @param actual the stored hash, for {@code HASH_CHAIN_BROKEN} only
 */
public record Discrepancy(
    DiscrepancyType type,
    String id,
    Long expectedMinor,
    Long actualMinor,
    String expected,
    String actual) {

  /** A 32-byte HMAC as {@code HexFormat.of()} prints it (ADR-0010 §5). */
  private static final Pattern HEX_HMAC = Pattern.compile("[0-9a-f]{64}");

  /**
   * Checks that exactly the pair for this type is set.
   *
   * @throws IllegalArgumentException if a money discrepancy has hashes or a chain break has amounts
   */
  public Discrepancy {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(id, "id");
    boolean hashes =
        expected != null && actual != null && expectedMinor == null && actualMinor == null;
    boolean amounts =
        expectedMinor != null && actualMinor != null && expected == null && actual == null;
    if (type == DiscrepancyType.HASH_CHAIN_BROKEN ? !hashes : !amounts) {
      throw new IllegalArgumentException("wrong expected/actual fields for " + type);
    }
    if (hashes && !(HEX_HMAC.matcher(expected).matches() && HEX_HMAC.matcher(actual).matches())) {
      throw new IllegalArgumentException("expected and actual must be 64 lowercase hex characters");
    }
  }

  /** A currency whose entries sum to {@code sumMinor} instead of zero (FR-5.2). */
  public static Discrepancy currencyNotZero(String currency, long sumMinor) {
    return new Discrepancy(DiscrepancyType.CURRENCY_NOT_ZERO, currency, 0L, sumMinor, null, null);
  }

  /** A transaction whose entries sum to {@code sumMinor} instead of zero (FR-5.3). */
  public static Discrepancy unbalancedTransaction(UUID transactionId, long sumMinor) {
    return new Discrepancy(
        DiscrepancyType.UNBALANCED_TRANSACTION, transactionId.toString(), 0L, sumMinor, null, null);
  }

  /** A wallet whose cached balance differs from the sum of its entries (FR-5.4). */
  public static Discrepancy balanceMismatch(UUID walletId, long entriesSumMinor, long cachedMinor) {
    return new Discrepancy(
        DiscrepancyType.BALANCE_MISMATCH,
        walletId.toString(),
        entriesSumMinor,
        cachedMinor,
        null,
        null);
  }

  /**
   * An entry whose recomputed HMAC differs from the stored one, or which follows a sequence gap
   * (FR-5.5).
   *
   * @param expectedHex the recomputed HMAC, 64 lowercase hex characters
   * @param actualHex the stored HMAC, 64 lowercase hex characters
   */
  public static Discrepancy hashChainBroken(UUID entryId, String expectedHex, String actualHex) {
    return new Discrepancy(
        DiscrepancyType.HASH_CHAIN_BROKEN, entryId.toString(), null, null, expectedHex, actualHex);
  }
}
