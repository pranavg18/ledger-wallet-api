package com.ledgerwallet.repository;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** {@link Clock} backed by a {@link java.time.Clock}, the system UTC clock in production. */
public final class SystemClock implements Clock {

  private final java.time.Clock source;

  /** Uses the system clock in UTC. */
  public SystemClock() {
    this(java.time.Clock.systemUTC());
  }

  /** Uses {@code source}, e.g. a fixed clock in a test. */
  public SystemClock(java.time.Clock source) {
    this.source = Objects.requireNonNull(source, "source");
  }

  @Override
  public Instant now() {
    return source.instant().truncatedTo(ChronoUnit.MICROS);
  }
}
