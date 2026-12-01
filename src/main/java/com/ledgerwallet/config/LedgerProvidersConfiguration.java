package com.ledgerwallet.config;

import com.ledgerwallet.domain.SupportedCurrencies;
import com.ledgerwallet.repository.Clock;
import com.ledgerwallet.repository.IdGenerator;
import com.ledgerwallet.repository.RandomIdGenerator;
import com.ledgerwallet.repository.SystemClock;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The provider beans services depend on (SE-6, C-4), and the supported currencies (FR-1.2). */
@Configuration(proxyBeanMethods = false)
public class LedgerProvidersConfiguration {

  @Bean
  Clock clock() {
    return new SystemClock();
  }

  @Bean
  IdGenerator idGenerator() {
    return new RandomIdGenerator();
  }

  @Bean
  SupportedCurrencies supportedCurrencies(
      @Value("${ledger.supported-currencies:INR,USD,EUR}") List<String> codes) {
    return new SupportedCurrencies(codes);
  }
}
