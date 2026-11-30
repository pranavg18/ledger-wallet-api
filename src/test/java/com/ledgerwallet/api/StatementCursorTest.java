package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** FR-1.5, ADR-0005 §4: the statement cursor is opaque and round-trips. */
class StatementCursorTest {

  @Test
  void roundTrips() {
    StatementCursor cursor = new StatementCursor(Long.MAX_VALUE);

    assertThat(cursor.encode()).matches("[A-Za-z0-9_-]+");
    assertThat(StatementCursor.decode(cursor.encode())).isEqualTo(cursor);
  }

  /** Anything this API didn't issue is rejected, so the client gets a 400. */
  @Test
  void rejectsForeignValues() {
    for (String bad : new String[] {"!!", "MA", "LTE", "OTk5OTk5OTk5OTk5OTk5OTk5OTk", "YWJj", ""}) {
      assertThatThrownBy(() -> StatementCursor.decode(bad))
          .as(bad)
          .isInstanceOf(IllegalArgumentException.class);
    }
  }
}
