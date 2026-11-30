package com.ledgerwallet.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** ADR-0008 §3: written times keep microseconds, the precision timestamptz stores. */
class SystemClockTest {

  @Test
  void truncatesToMicroseconds() {
    Instant withNanos = Instant.parse("2026-11-29T10:15:30.123456789Z");
    Clock clock = new SystemClock(java.time.Clock.fixed(withNanos, ZoneOffset.UTC));

    assertThat(clock.now()).isEqualTo(Instant.parse("2026-11-29T10:15:30.123456Z"));
  }
}
