package com.ledgerwallet.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Everything the FR-4.6 HMAC covers for one ledger entry: the entry's own columns and its
 * transaction's FR-4.5 columns, in the terms of ADR-0008 §3.
 *
 * <p>The posting engine builds one per entry it writes, and the chain walk builds one per entry it
 * reads. Keeping this separate from the ledger model means the hash format, which must never change
 * once entries exist, doesn't move when the model does.
 *
 * @param entryId {@code ledger_entries.id}
 * @param walletId {@code ledger_entries.wallet_id}
 * @param seq the entry's position in its wallet's chain, from 1
 * @param currency ISO 4217 code, three upper-case letters
 * @param amountMinor signed amount in minor units, never zero (ADR-0005)
 * @param transactionId {@code ledger_transactions.id}
 * @param transactionType {@code DEPOSIT}, {@code TRANSFER} or {@code REVERSAL}
 * @param transactionCreatedAt the transaction's time, at microsecond precision, because PostgreSQL
 *     {@code timestamptz} stores no more (ADR-0008 §3)
 * @param idempotencyKey the key the transaction ran under
 * @param description the description or reversal reason, or {@code null}
 * @param reversesTransactionId the reversed transaction for a {@code REVERSAL}, otherwise {@code
 *     null}
 */
public record EntryHashInput(
    UUID entryId,
    UUID walletId,
    long seq,
    String currency,
    long amountMinor,
    UUID transactionId,
    String transactionType,
    Instant transactionCreatedAt,
    String idempotencyKey,
    String description,
    UUID reversesTransactionId) {

  private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
  private static final Set<String> TYPES = Set.of("DEPOSIT", "TRANSFER", "REVERSAL");

  /**
   * Validates the input, so a value that couldn't round-trip through the database is rejected
   * before it is hashed.
   *
   * @throws IllegalArgumentException if a value breaks the ADR-0005 or ADR-0008 rules, in
   *     particular a {@code transactionCreatedAt} with sub-microsecond digits
   */
  public EntryHashInput {
    Objects.requireNonNull(entryId, "entryId");
    Objects.requireNonNull(walletId, "walletId");
    Objects.requireNonNull(currency, "currency");
    Objects.requireNonNull(transactionId, "transactionId");
    Objects.requireNonNull(transactionType, "transactionType");
    Objects.requireNonNull(transactionCreatedAt, "transactionCreatedAt");
    Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    if (seq < 1) {
      throw new IllegalArgumentException("seq must be at least 1");
    }
    if (amountMinor == 0) {
      throw new IllegalArgumentException("amountMinor must not be zero");
    }
    if (!CURRENCY.matcher(currency).matches()) {
      throw new IllegalArgumentException("currency must be three upper-case letters");
    }
    if (!TYPES.contains(transactionType)) {
      throw new IllegalArgumentException("transactionType must be DEPOSIT, TRANSFER or REVERSAL");
    }
    if (transactionCreatedAt.getNano() % 1_000 != 0) {
      throw new IllegalArgumentException(
          "transactionCreatedAt must be truncated to microseconds (ADR-0008 §3)");
    }
    if (transactionType.equals("REVERSAL") != (reversesTransactionId != null)) {
      throw new IllegalArgumentException(
          "reversesTransactionId must be set exactly when the type is REVERSAL");
    }
  }
}
