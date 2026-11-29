package com.ledgerwallet.config;

import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.repository.ReconciliationQueries;
import com.ledgerwallet.service.HashChainService;
import com.ledgerwallet.service.HmacHashChainService;
import com.ledgerwallet.service.ReconciliationService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Wires the FR-5 reconciliation and the FR-5.5 chain walk over the real queries and the {@code
 * LEDGER_HMAC_KEY} hasher (ADR-0008).
 *
 * <p>{@code checkedAt} comes from the system time, truncated to microseconds like every stored
 * timestamp. When the {@code Clock} provider (#98) is merged, it replaces the lambda below, so
 * tests can fix the time (SE-6).
 */
@Configuration(proxyBeanMethods = false)
public class ReconciliationConfiguration {

  @Bean
  HashChainService hashChainService(ReconciliationQueries queries, EntryHasher hasher) {
    return new HmacHashChainService(queries, hasher);
  }

  @Bean
  ReconciliationService reconciliationService(
      ReconciliationQueries queries,
      HashChainService chains,
      PlatformTransactionManager transactionManager) {
    return new ReconciliationService(
        queries, chains, transactionManager, () -> Instant.now().truncatedTo(ChronoUnit.MICROS));
  }
}
