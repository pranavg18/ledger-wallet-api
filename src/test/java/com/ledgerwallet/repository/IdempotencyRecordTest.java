package com.ledgerwallet.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Value semantics and defensive copying for persisted idempotency records (FR-2.3, TQ-1). */
class IdempotencyRecordTest {

  @Test
  void comparesFingerprintsByValueAndKeepsDefensiveCopies() {
    byte[] fingerprint = new byte[] {1, 2, 3};
    IdempotencyRepository.IdempotencyRecord first = record(fingerprint);
    IdempotencyRepository.IdempotencyRecord second = record(new byte[] {1, 2, 3});

    fingerprint[0] = 9;
    first.requestFingerprint()[1] = 9;

    assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
    assertThat(first.toString()).contains("3 bytes").doesNotContain("[1, 2, 3]");
    assertThat(first.requestFingerprint()).containsExactly(1, 2, 3);
  }

  private static IdempotencyRepository.IdempotencyRecord record(byte[] fingerprint) {
    return new IdempotencyRepository.IdempotencyRecord(
        "key", fingerprint, 201, "application/json", "{}", Instant.parse("2026-01-01T00:00:00Z"));
  }
}
