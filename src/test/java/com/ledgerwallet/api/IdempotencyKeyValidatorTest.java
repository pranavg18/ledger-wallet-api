package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** FR-2.2, NFR-SEC-1: accept one printable-ASCII key and reject missing or malformed headers. */
class IdempotencyKeyValidatorTest {

  /** FR-2.2: absent and repeated values map to the missing and invalid problem codes. */
  @Test
  void reportsMissingAndRepeatedHeaders() {
    assertThat(IdempotencyKeyValidator.errorFor(List.of()))
        .isEqualTo(ProblemType.IDEMPOTENCY_KEY_MISSING);
    assertThat(IdempotencyKeyValidator.errorFor(List.of("key", "key")))
        .isEqualTo(ProblemType.IDEMPOTENCY_KEY_INVALID);
    assertThat(IdempotencyKeyValidator.errorFor(List.of("key", "other")))
        .isEqualTo(ProblemType.IDEMPOTENCY_KEY_INVALID);
  }

  /** FR-2.2: one printable-ASCII value accepts the inclusive 1/255 boundaries and spaces. */
  @Test
  void acceptsThePrintableAsciiLengthBoundariesAndInnerSpace() {
    assertThat(IdempotencyKeyValidator.errorFor(List.of("x"))).isNull();
    assertThat(IdempotencyKeyValidator.errorFor(List.of("x".repeat(255)))).isNull();
    assertThat(IdempotencyKeyValidator.errorFor(List.of("key with space"))).isNull();
    assertThat(IdempotencyKeyValidator.errorFor(List.of("~"))).isNull();
  }

  /** FR-2.2, NFR-SEC-1: empty, oversized, tab and non-ASCII values are invalid. */
  @Test
  void rejectsEmptyOversizedTabAndNonAsciiValues() {
    assertThat(IdempotencyKeyValidator.errorFor(List.of("")))
        .isEqualTo(ProblemType.IDEMPOTENCY_KEY_INVALID);
    assertThat(IdempotencyKeyValidator.errorFor(List.of("x".repeat(256))))
        .isEqualTo(ProblemType.IDEMPOTENCY_KEY_INVALID);
    assertThat(IdempotencyKeyValidator.errorFor(List.of("left\tright")))
        .isEqualTo(ProblemType.IDEMPOTENCY_KEY_INVALID);
    assertThat(IdempotencyKeyValidator.errorFor(List.of("café")))
        .isEqualTo(ProblemType.IDEMPOTENCY_KEY_INVALID);
  }
}
