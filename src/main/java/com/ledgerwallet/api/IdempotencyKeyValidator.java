package com.ledgerwallet.api;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** Validates the single global {@code Idempotency-Key} header required by FR-2.2. */
public final class IdempotencyKeyValidator {

  private static final Pattern PRINTABLE_ASCII = Pattern.compile("[\\x20-\\x7E]{1,255}");

  private IdempotencyKeyValidator() {}

  /**
   * Returns the problem type for a missing or malformed header, or {@code null} when valid.
   *
   * @param values all values returned by the servlet request for the header
   */
  public static ProblemType errorFor(List<String> values) {
    Objects.requireNonNull(values, "values");
    if (values.isEmpty()) {
      return ProblemType.IDEMPOTENCY_KEY_MISSING;
    }
    if (values.size() != 1 || values.getFirst() == null) {
      return ProblemType.IDEMPOTENCY_KEY_INVALID;
    }
    return PRINTABLE_ASCII.matcher(values.getFirst()).matches()
        ? null
        : ProblemType.IDEMPOTENCY_KEY_INVALID;
  }
}
