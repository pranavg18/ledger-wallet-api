package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerwallet.repository.IdempotencyRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class IdempotencyPurgeJobTest {

  /** FR-2.7: purge cutoff is 24 hours before the injected fake clock. */
  @Test
  void purgesRecordsOlderThanTwentyFourHoursUsingTheInjectedClock() {
    IdempotencyRepository repository = mock(IdempotencyRepository.class);
    Clock clock = Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneOffset.UTC);
    when(repository.deleteOlderThan(Instant.parse("2026-11-28T12:00:00Z"))).thenReturn(3);
    IdempotencyPurgeJob job = new IdempotencyPurgeJob(repository, clock);

    assertThat(job.purgeExpired()).isEqualTo(3);
    verify(repository).deleteOlderThan(Instant.parse("2026-11-28T12:00:00Z"));
  }
}
