package com.ledgerwallet.domain;

import java.io.Serial;
import java.util.List;
import java.util.Objects;

/**
 * The only exception services and repositories throw for a business or service-level rule (ADR-0010
 * §6).
 *
 * <p>It carries an {@link ErrorCode}, a safe {@code detail} for the problem response and, for
 * {@link ErrorCode#VALIDATION_FAILED} only, the invalid fields. It holds no HTTP details. The
 * {@code api} layer decides the status, title and type (NFR-MNT-1). Repositories throw it for the
 * named unique constraints, e.g. {@link ErrorCode#EMAIL_ALREADY_EXISTS}.
 */
public final class DomainException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  private final ErrorCode code;
  private final String detail;
  private final transient List<FieldViolation> violations;

  /**
   * Creates an error with no field list.
   *
   * @param code what went wrong
   * @param detail a short English sentence for the client, with no stack traces, SQL or class names
   *     (NFR-SEC-5)
   */
  public DomainException(ErrorCode code, String detail) {
    this(code, detail, List.of());
  }

  /**
   * Creates an error with invalid fields.
   *
   * @param code what went wrong; must be {@link ErrorCode#VALIDATION_FAILED} if {@code violations}
   *     is not empty
   * @param detail a short English sentence for the client (NFR-SEC-5)
   * @param violations the invalid fields, copied
   * @throws IllegalArgumentException if violations are given for any other code
   */
  public DomainException(ErrorCode code, String detail, List<FieldViolation> violations) {
    super(Objects.requireNonNull(code, "code") + ": " + Objects.requireNonNull(detail, "detail"));
    this.code = code;
    this.detail = detail;
    this.violations = List.copyOf(Objects.requireNonNull(violations, "violations"));
    if (!this.violations.isEmpty() && code != ErrorCode.VALIDATION_FAILED) {
      throw new IllegalArgumentException("field violations are only allowed for VALIDATION_FAILED");
    }
  }

  /** Returns what went wrong. */
  public ErrorCode code() {
    return code;
  }

  /** Returns the client-safe detail for the problem response. */
  public String detail() {
    return detail;
  }

  /** Returns the invalid fields, empty unless the code is {@link ErrorCode#VALIDATION_FAILED}. */
  public List<FieldViolation> violations() {
    return violations == null ? List.of() : violations;
  }
}
