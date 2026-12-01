package com.ledgerwallet.repository;

import java.security.SecureRandom;
import java.util.Objects;
import java.util.UUID;

/**
 * {@link IdGenerator} using {@link SecureRandom}. JDK 21 has no UUID v7 factory, so v7 is built
 * here from RFC 9562 §5.7 rather than adding a library (ADR-0005 §5, A-5).
 *
 * <p>Thread-safe: {@code SecureRandom} is, and nothing else is shared.
 */
public final class RandomIdGenerator implements IdGenerator {

  private static final long VERSION_7 = 0x7000L;
  private static final long VARIANT_MASK = 0x3FFF_FFFF_FFFF_FFFFL;
  private static final long VARIANT_RFC = 0x8000_0000_0000_0000L;
  private static final long MAX_TIMESTAMP = (1L << 48) - 1;

  private final java.time.Clock clock;
  private final SecureRandom random;

  /** Uses the system UTC clock for v7 timestamps. */
  public RandomIdGenerator() {
    this(java.time.Clock.systemUTC(), new SecureRandom());
  }

  /** Uses {@code clock} for v7 timestamps and {@code random} for the random bits. */
  public RandomIdGenerator(java.time.Clock clock, SecureRandom random) {
    this.clock = Objects.requireNonNull(clock, "clock");
    this.random = Objects.requireNonNull(random, "random");
  }

  @Override
  public UUID newV4() {
    return UUID.randomUUID();
  }

  @Override
  public UUID newV7() {
    long millis = clock.millis();
    if (millis < 0 || millis > MAX_TIMESTAMP) {
      throw new IllegalStateException("clock is outside the UUID v7 timestamp range");
    }
    // unix_ts_ms (48 bits) | ver (4 bits) | rand_a (12 bits)
    long mostSigBits = (millis << 16) | VERSION_7 | (random.nextInt() & 0x0FFF);
    // var (2 bits, 0b10) | rand_b (62 bits)
    long leastSigBits = (random.nextLong() & VARIANT_MASK) | VARIANT_RFC;
    return new UUID(mostSigBits, leastSigBits);
  }
}
