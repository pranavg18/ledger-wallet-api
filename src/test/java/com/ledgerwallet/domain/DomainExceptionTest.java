package com.ledgerwallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The exception services throw carries only HTTP-free error data (ADR-0010 §6, NFR-MNT-1). */
class DomainExceptionTest {

  /** NFR-USE-1: the code and the client-safe detail are kept as given. */
  @Test
  void keepsTheCodeAndDetail() {
    DomainException e = new DomainException(ErrorCode.INSUFFICIENT_FUNDS, "Not enough money.");

    assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS);
    assertThat(e.detail()).isEqualTo("Not enough money.");
    assertThat(e.violations()).isEmpty();
    assertThat(e.getMessage()).contains("INSUFFICIENT_FUNDS");
  }

  /** ADR-0010 §3: a validation error lists its fields, copied so later changes don't leak in. */
  @Test
  void copiesFieldViolationsForValidationErrors() {
    List<FieldViolation> fields = new ArrayList<>();
    fields.add(new FieldViolation("currency", "must be a supported currency"));
    DomainException e = new DomainException(ErrorCode.VALIDATION_FAILED, "Invalid.", fields);
    fields.clear();

    assertThat(e.violations())
        .containsExactly(new FieldViolation("currency", "must be a supported currency"));
  }

  /** ADR-0010 §3: only VALIDATION_FAILED may carry field violations. */
  @Test
  void rejectsFieldViolationsOnOtherCodes() {
    List<FieldViolation> fields = List.of(new FieldViolation("amountMinor", "too big"));

    assertThatThrownBy(() -> new DomainException(ErrorCode.INSUFFICIENT_FUNDS, "x", fields))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** ADR-0010 §3: a violation always names its field. */
  @Test
  void rejectsABlankFieldName() {
    assertThatThrownBy(() -> new FieldViolation(" ", "x"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
