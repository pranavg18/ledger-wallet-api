package com.ledgerwallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The hash input only accepts values that round-trip through the database (FR-4.6, ADR-0008). */
class EntryHashInputTest {

  private static final Instant MICROS = Instant.parse("2026-11-29T10:15:30.123456Z");

  private static EntryHashInput transfer(long seq, long amount, Instant createdAt) {
    return new EntryHashInput(
        UUID.randomUUID(),
        UUID.randomUUID(),
        seq,
        "INR",
        amount,
        UUID.randomUUID(),
        "TRANSFER",
        createdAt,
        "key-1",
        null,
        null);
  }

  /** FR-4.6: a valid transfer entry with no description is accepted. */
  @Test
  void acceptsAValidEntry() {
    assertThat(transfer(1, -1_000, MICROS).seq()).isEqualTo(1);
  }

  /** ADR-0008 §3: a timestamp with nanosecond digits wouldn't survive timestamptz, so it fails. */
  @Test
  void rejectsATimestampNotTruncatedToMicroseconds() {
    Instant nanos = MICROS.plusNanos(1);

    assertThatThrownBy(() -> transfer(1, -1_000, nanos))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("microseconds");
  }

  /** ADR-0005: sequence numbers start at 1 and amounts are never zero (NFR-DB-2). */
  @Test
  void rejectsSequenceZeroAndZeroAmount() {
    assertThatThrownBy(() -> transfer(0, -1_000, MICROS))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> transfer(1, 0, MICROS)).isInstanceOf(IllegalArgumentException.class);
  }

  /** FR-4.5: only the three transaction types exist, and only a reversal points to another. */
  @Test
  void rejectsUnknownTypesAndMisplacedReversalReferences() {
    UUID id = UUID.randomUUID();
    assertThatThrownBy(
            () -> new EntryHashInput(id, id, 1, "INR", 5, id, "REFUND", MICROS, "k", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new EntryHashInput(id, id, 1, "INR", 5, id, "REVERSAL", MICROS, "k", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new EntryHashInput(id, id, 1, "INR", 5, id, "TRANSFER", MICROS, "k", null, id))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** ADR-0008 §3: each chain starts from 32 zero bytes, and callers get their own copy. */
  @Test
  void genesisIsAFreshArrayOfThirtyTwoZeroBytes() {
    byte[] first = EntryHasher.genesis();
    first[0] = 1;

    assertThat(EntryHasher.genesis()).hasSize(EntryHasher.HASH_LENGTH).containsOnly(0);
  }
}
