package com.ledgerwallet.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-0005 §5: v4 for users and wallets, our own RFC 9562 v7 for the ledger tables. */
class RandomIdGeneratorTest {

  private static final Instant AT = Instant.parse("2026-11-29T10:15:30.123Z");

  private final IdGenerator ids =
      new RandomIdGenerator(java.time.Clock.fixed(AT, ZoneOffset.UTC), new SecureRandom());

  @Test
  void v4HasVersion4AndTheRfcVariant() {
    UUID id = ids.newV4();

    assertThat(id.version()).isEqualTo(4);
    assertThat(id.variant()).isEqualTo(2);
  }

  /** RFC 9562 §5.7: the first 48 bits are the Unix time in milliseconds. */
  @Test
  void v7CarriesTheMillisecondTimestampVersionAndVariant() {
    UUID id = ids.newV7();

    assertThat(id.version()).isEqualTo(7);
    assertThat(id.variant()).isEqualTo(2);
    assertThat(id.getMostSignificantBits() >>> 16).isEqualTo(AT.toEpochMilli());
  }

  /** The random bits differ even within one millisecond. */
  @Test
  void v7IsUniqueWithinOneMillisecond() {
    Set<UUID> seen = new HashSet<>();
    for (int i = 0; i < 10_000; i++) {
      seen.add(ids.newV7());
    }

    assertThat(seen).hasSize(10_000);
  }

  /** Later milliseconds give larger values in PostgreSQL's unsigned byte order. */
  @Test
  void v7FromALaterMillisecondSortsAfter() {
    IdGenerator later =
        new RandomIdGenerator(
            java.time.Clock.fixed(AT.plusMillis(1), ZoneOffset.UTC), new SecureRandom());

    String first = ids.newV7().toString();
    String second = later.newV7().toString();

    assertThat(second).isGreaterThan(first);
  }
}
