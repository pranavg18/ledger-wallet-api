package com.ledgerwallet.service;

import com.ledgerwallet.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * NFR-PERF-2 with many short chains: 100,000 entries over 50,001 wallets. Own fresh database.
 *
 * <p>This is the shape that failed (median 19.6 s) while chains were read with one query per
 * wallet. The single streamed walk fixed it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "ledger.test-database=reconciliation-performance-many-wallets")
class ReconciliationPerformanceManyWalletsIT extends ReconciliationPerformanceSupport {

  /** NFR-PERF-2: under 5 seconds with one entry per user wallet, so 50,001 separate chains. */
  @Test
  void reconcilesOneHundredThousandEntriesInManyShortChainsInUnderFiveSeconds() throws Exception {
    assertReconcilesWithinBudget(50_000);
  }
}
