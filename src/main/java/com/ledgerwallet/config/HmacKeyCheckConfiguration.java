package com.ledgerwallet.config;

import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.Clock;
import com.ledgerwallet.repository.LedgerMetadataRepository;
import com.ledgerwallet.service.HmacKeyVerifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Runs the FR-4.6 key check at startup: the application refuses to start if {@code LEDGER_HMAC_KEY}
 * isn't the key the ledger was created with (ADR-0008 §5).
 *
 * <p>It runs as a {@link SmartInitializingSingleton}, which Spring calls once every singleton
 * exists. By then Flyway's initializer has migrated the schema, and the embedded web server hasn't
 * opened its port yet (that happens when the context finishes refreshing), so a wrong key stops the
 * application before it serves a single request. The check runs outside any transaction, as {@link
 * HmacKeyVerifier} requires. There is deliberately no setting to turn it off.
 *
 * <p>The time recorded on a new ledger comes from the {@link Clock} provider, already truncated to
 * microseconds (SE-6).
 */
@Configuration(proxyBeanMethods = false)
public class HmacKeyCheckConfiguration {

  private static final Logger LOG = LoggerFactory.getLogger(HmacKeyCheckConfiguration.class);

  @Bean
  SmartInitializingSingleton hmacKeyCheckOnStartup(
      LedgerMetadataRepository metadata, HmacSha256EntryHasher hasher, Clock clock) {
    return () -> {
      new HmacKeyVerifier(metadata, hasher).verify(clock.now());
      LOG.info("LEDGER_HMAC_KEY matches the key this ledger was created with (FR-4.6)");
    };
  }
}
