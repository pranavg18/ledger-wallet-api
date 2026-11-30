package com.ledgerwallet.repository;

import java.time.Instant;

/**
 * The current time, behind an interface so tests can fix or advance it (SE-6, C-4), e.g. to show
 * the 24-hour idempotency purge (FR-2.7).
 *
 * <p>Every timestamp the service writes comes from here. Not to be confused with {@link
 * java.time.Clock}, which {@link SystemClock} wraps.
 */
public interface Clock {

  /**
   * Returns the current UTC instant, truncated to microseconds. PostgreSQL {@code timestamptz}
   * keeps no more, and the FR-4.6 HMAC covers a transaction's time, so a value must read back from
   * the database exactly as it was hashed (ADR-0008 §3).
   */
  Instant now();
}
