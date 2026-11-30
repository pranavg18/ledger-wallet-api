package com.ledgerwallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A stored transaction always satisfies the ledger rules (NFR-INT-1, FR-4.5, ADR-0005). */
class LedgerTransactionTest {

  private static final UUID TX = UUID.randomUUID();
  private static final Instant AT = Instant.parse("2026-11-29T10:15:30.123456Z");

  /** NFR-INT-1: entries that sum to zero are accepted and kept in order. */
  @Test
  void acceptsABalancedTransaction() {
    List<Entry> entries = List.of(entry(TX, -500), entry(TX, 500));

    LedgerTransaction tx =
        new LedgerTransaction(TX, TransactionType.TRANSFER, "Rent", "k1", null, AT, entries);

    assertThat(tx.entries()).containsExactlyElementsOf(entries);
  }

  /** NFR-INT-1: unbalanced entries are rejected before anything is written. */
  @Test
  void rejectsUnbalancedEntries() {
    assertThatThrownBy(() ->
            new LedgerTransaction(
                TX,
                TransactionType.TRANSFER,
                null,
                "k2",
                null,
                AT,
                List.of(entry(TX, -500), entry(TX, 499))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** ADR-0005: every entry belongs to its transaction, and there are at least two. */
  @Test
  void rejectsForeignOrTooFewEntries() {
    assertThatThrownBy(() ->
            new LedgerTransaction(
                TX,
                TransactionType.TRANSFER,
                null,
                "k3",
                null,
                AT,
                List.of(entry(TX, -500), entry(UUID.randomUUID(), 500))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new LedgerTransaction(TX, TransactionType.TRANSFER, null, "k4", null, AT, List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** ADR-0008 §3: the time must survive a round trip through timestamptz unchanged. */
  @Test
  void rejectsSubMicrosecondTimes() {
    assertThatThrownBy(() ->
            new LedgerTransaction(
                TX,
                TransactionType.TRANSFER,
                null,
                "k5",
                null,
                AT.plusNanos(1),
                List.of(entry(TX, -1), entry(TX, 1))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("microseconds");
  }

  /** TBD-2, FR-4.6: an entry is never zero, starts at seq 1 and carries a 32-byte HMAC. */
  @Test
  void entryRejectsZeroAmountsBadSeqAndShortHmacs() {
    UUID wallet = UUID.randomUUID();
    assertThatThrownBy(() ->
            new Entry(UUID.randomUUID(), TX, wallet, Money.ofMinor(0, "INR"), 1, new byte[32]))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new Entry(UUID.randomUUID(), TX, wallet, Money.ofMinor(5, "INR"), 0, new byte[32]))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new Entry(UUID.randomUUID(), TX, wallet, Money.ofMinor(5, "INR"), 1, new byte[31]))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** FR-4.1: an entry's HMAC can't be changed through the record, and compares by content. */
  @Test
  void entryCopiesItsHmac() {
    byte[] hmac = new byte[32];
    Entry entry =
        new Entry(UUID.randomUUID(), TX, UUID.randomUUID(), Money.ofMinor(5, "INR"), 1, hmac);

    hmac[0] = 1;
    entry.hmac()[1] = 1;

    assertThat(entry.hmac()).isEqualTo(new byte[32]);
    assertThat(entry)
        .isEqualTo(new Entry(entry.id(), TX, entry.walletId(), entry.amount(), 1, new byte[32]));
  }

  private static Entry entry(UUID transactionId, long amount) {
    return new Entry(
        UUID.randomUUID(),
        transactionId,
        UUID.randomUUID(),
        Money.ofMinor(amount, "INR"),
        1,
        new byte[32]);
  }
}
