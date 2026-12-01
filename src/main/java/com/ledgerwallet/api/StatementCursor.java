package com.ledgerwallet.api;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Pattern;
import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

/**
 * The opaque {@code cursor} of a statement page (FR-1.5, ADR-0005 §4): the last {@code seq} the
 * previous page returned, base64url-encoded so clients don't build it themselves.
 *
 * @param beforeSeq the next page holds entries with a lower {@code seq}
 */
public record StatementCursor(long beforeSeq) {

  private static final Pattern DIGITS = Pattern.compile("[1-9][0-9]{0,18}");

  public StatementCursor {
    if (beforeSeq < 1) {
      throw new IllegalArgumentException("beforeSeq must be at least 1");
    }
  }

  /** Returns the cursor string for the client. */
  public String encode() {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(Long.toString(beforeSeq).getBytes(StandardCharsets.US_ASCII));
  }

  /**
   * Reads a cursor string.
   *
   * @throws IllegalArgumentException if it isn't one this API issued
   */
  public static StatementCursor decode(String cursor) {
    String digits = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII);
    if (!DIGITS.matcher(digits).matches()) {
      throw new IllegalArgumentException("not a statement cursor");
    }
    return new StatementCursor(Long.parseLong(digits));
  }

  /**
   * Lets Spring MVC bind {@code ?cursor=}. A value that doesn't decode becomes 400 {@code
   * VALIDATION_FAILED} on the {@code cursor} parameter, through the usual type-mismatch handling.
   */
  @Component
  static class FromString implements Converter<String, StatementCursor> {

    @Override
    public StatementCursor convert(String source) {
      return decode(source);
    }
  }
}
