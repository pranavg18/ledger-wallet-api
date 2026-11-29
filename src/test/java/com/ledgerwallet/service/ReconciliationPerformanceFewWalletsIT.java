package com.ledgerwallet.service;

import com.ledgerwallet.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** NFR-PERF-2 with long chains: 100,000 entries over 1,001 wallets. Own fresh database. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "ledger.test-database=reconciliation-performance-few-wallets")
class ReconciliationPerformanceFewWalletsIT extends ReconciliationPerformanceSupport {

  /** NFR-PERF-2: under 5 seconds with 50 entries per user wallet and 50,000 on the system one. */
  @Test
  void reconcilesOneHundredThousandEntriesInLongChainsInUnderFiveSeconds() throws Exception {
    assertReconcilesWithinBudget(1_000);
  }
}
