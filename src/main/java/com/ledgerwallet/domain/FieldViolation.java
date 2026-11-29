package com.ledgerwallet.domain;

import java.util.Objects;

/**
 * One invalid request field found by a service-level rule, for a {@link
 * ErrorCode#VALIDATION_FAILED} error (ADR-0010 §3).
 *
 * <p>The {@code api} layer turns it into an {@code errors} item with the JSON pointer {@code
 * #/<field>}.
 *
 * @param field the request field's name as the client sent it, e.g. {@code currency}
 * @param detail a fixed English message, never echoing internal state (NFR-SEC-5)
 */
public record FieldViolation(String field, String detail) {

  public FieldViolation {
    Objects.requireNonNull(field, "field");
    Objects.requireNonNull(detail, "detail");
    if (field.isBlank()) {
      throw new IllegalArgumentException("field must not be blank");
    }
  }
}
