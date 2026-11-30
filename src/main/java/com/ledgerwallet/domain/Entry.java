package com.ledgerwallet.domain;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * One signed line of a ledger transaction, on one wallet (FR-4.5, ADR-0005).
 *
 * <p>{@code seq} and {@code hmac} are assigned by the posting engine under the wallet lock: {@code
 * seq} is the wallet's {@code max(seq) + 1}, and {@code hmac} chains to the previous entry
 * (ADR-0006 §3, ADR-0008 §3). Entries are never updated or deleted (FR-4.1).
 *
 * @param id UUID v7 from {@code IdGenerator} (ADR-0005 §5)
 * @param transactionId the transaction this entry belongs to
 * @param walletId the wallet it posts to; its currency is {@code amount}'s (composite foreign key)
 * @param amount signed and never zero: negative takes money out, positive puts it in (TBD-2)
 * @param seq the wallet's chain position, from 1
 * @param hmac the {@value EntryHasher#HASH_LENGTH}-byte HMAC-SHA-256; copied in and out
 */
public record Entry(
    UUID id, UUID transactionId, UUID walletId, Money amount, long seq, byte[] hmac) {

  public Entry {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(transactionId, "transactionId");
    Objects.requireNonNull(walletId, "walletId");
    Objects.requireNonNull(amount, "amount");
    Objects.requireNonNull(hmac, "hmac");
    if (amount.minorUnits() == 0) {
      throw new IllegalArgumentException("amount must not be zero (TBD-2)");
    }
    if (seq < 1) {
      throw new IllegalArgumentException("seq must be at least 1");
    }
    if (hmac.length != EntryHasher.HASH_LENGTH) {
      throw new IllegalArgumentException("hmac must be " + EntryHasher.HASH_LENGTH + " bytes");
    }
    hmac = hmac.clone();
  }

  /** Returns a copy of the HMAC, so the stored value can't be changed through this record. */
  @Override
  public byte[] hmac() {
    return hmac.clone();
  }

  /** Compares every component, the HMAC by content. */
  @Override
  public boolean equals(Object other) {
    return other instanceof Entry e
        && id.equals(e.id)
        && transactionId.equals(e.transactionId)
        && walletId.equals(e.walletId)
        && amount.equals(e.amount)
        && seq == e.seq
        && Arrays.equals(hmac, e.hmac);
  }

  @Override
  public int hashCode() {
    return Objects.hash(id, transactionId, walletId, amount, seq, Arrays.hashCode(hmac));
  }

  @Override
  public String toString() {
    return "Entry[id=%s, transactionId=%s, walletId=%s, amount=%s, seq=%d, hmac=%s]"
        .formatted(id, transactionId, walletId, amount, seq, HexFormat.of().formatHex(hmac));
  }
}
