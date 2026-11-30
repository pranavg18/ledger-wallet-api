package com.ledgerwallet.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.fakes.FixedClock;
import com.ledgerwallet.repository.Clock;
import com.ledgerwallet.repository.LedgerMetadataRepository;
import com.ledgerwallet.service.ReconciliationService;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;

/**
 * The startup key check and reconciliation read the time from the shared {@link Clock} bean, never
 * the system time, so a fixed test clock fixes both (C-4, FR-4.6, FR-5).
 *
 * <p>The {@code Clock} bean is replaced by a {@link FixedClock} before the context starts, so the
 * startup key check already sees it. This class gets its own Spring context and fresh database (the
 * property below appears nowhere else), because the key check only records a time when it finds an
 * empty ledger.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "ledger.test-database=shared-clock-only")
class SharedClockIT {

  /** A time the system clock will never return during the test run. */
  private static final Instant FIXED = Instant.parse("2026-01-02T03:04:05.678901Z");

  @TestBean Clock clock;

  @Autowired ReconciliationService reconciliation;
  @Autowired JdbcClient jdbc;

  static Clock clock() {
    return new FixedClock(FIXED);
  }

  /** FR-4.6: the key check stored at startup on a new ledger has the configured clock's time. */
  @Test
  void keyCheckRecordsTheConfiguredClocksTime() {
    Instant createdAt =
        jdbc.sql("SELECT created_at FROM ledger_metadata WHERE name = :name")
            .param("name", LedgerMetadataRepository.HMAC_KEY_CHECK)
            .query(OffsetDateTime.class)
            .single()
            .toInstant();

    assertThat(createdAt).isEqualTo(FIXED).isEqualTo(clock.now());
  }

  /** FR-5: a reconciliation report's {@code checkedAt} is the configured clock's time. */
  @Test
  void reconciliationReportsTheConfiguredClocksTime() {
    assertThat(reconciliation.reconcile().checkedAt()).isEqualTo(FIXED).isEqualTo(clock.now());
  }
}
