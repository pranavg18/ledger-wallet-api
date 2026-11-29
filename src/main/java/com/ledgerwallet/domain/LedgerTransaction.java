package com.ledgerwallet.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A posted ledger transaction and its entries (FR-4.5, NFR-DB-1). Immutable once written (FR-4.1).
 *
 * <p>The constructor enforces what every stored transaction satisfies, so a value that breaks a
 * ledger rule can't reach the database: at least two entries that sum to zero per currency
 * (NFR-INT-1), each pointing back to this transaction, and {@code reversesTransactionId} set
 * exactly on a {@code REVERSAL} (FR-4.2).
 *
 * @param id UUID v7 from {@code IdGenerator} (ADR-0005 §5)
 * @param type deposit, transfer or reversal
 * @param description the client's description, or a reversal's reason; may be {@code null}
 * @param idempotencyKey the key the request ran under (FR-4.5); not unique (ADR-0005 §6)
 * @param reversesTransactionId the reversed transaction for a {@code REVERSAL}, otherwise {@code
 *     null}
 * @param createdAt from {@code Clock}, truncated to microseconds because {@code timestamptz} keeps
 *     no more and the HMAC covers it (ADR-0008 §3)
 * @param entries two or more entries, in the order they were posted; copied
 */
public record LedgerTransaction(
    UUID id,
    TransactionType type,
    String description,
    String idempotencyKey,
    UUID reversesTransactionId,
    Instant createdAt,
    List<Entry> entries) {

  public LedgerTransaction {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    Objects.requireNonNull(createdAt, "createdAt");
    entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
    if ((type == TransactionType.REVERSAL) != (reversesTransactionId != null)) {
      throw new IllegalArgumentException(
          "reversesTransactionId must be set exactly when the type is REVERSAL");
    }
    if (createdAt.getNano() % 1_000 != 0) {
      throw new IllegalArgumentException(
          "createdAt must be truncated to microseconds (ADR-0008 §3)");
    }
    if (entries.size() < 2) {
      throw new IllegalArgumentException("a transaction has at least two entries");
    }
    for (Entry entry : entries) {
      if (!entry.transactionId().equals(id)) {
        throw new IllegalArgumentException("every entry must belong to this transaction");
      }
    }
    BalancingRule.requireBalanced(entries.stream().map(Entry::amount).toList());
  }
}
