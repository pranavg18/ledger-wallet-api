package com.ledgerwallet.service;

import com.ledgerwallet.repository.IdempotencyRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Removes idempotency records older than 24 hours; records therefore remain for 24–25 hours. */
@Component
public class IdempotencyPurgeJob {

  private static final Duration RETENTION = Duration.ofHours(24);

  private final IdempotencyRepository repository;
  private final Clock clock;

  public IdempotencyPurgeJob(IdempotencyRepository repository, Clock clock) {
    this.repository = Objects.requireNonNull(repository, "repository");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /** Runs hourly with the cutoff derived from the injected clock (FR-2.7). */
  @Scheduled(cron = "0 0 * * * *", zone = "UTC")
  public int purgeExpired() {
    Instant cutoff = clock.instant().truncatedTo(ChronoUnit.MICROS).minus(RETENTION);
    return repository.deleteOlderThan(cutoff);
  }
}
