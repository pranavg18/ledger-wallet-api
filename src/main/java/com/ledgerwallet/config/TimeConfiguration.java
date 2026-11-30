package com.ledgerwallet.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Provides the UTC clock used for persisted timestamps and retention decisions. */
@Configuration(proxyBeanMethods = false)
public class TimeConfiguration {

  @Bean
  Clock applicationClock() {
    return Clock.systemUTC();
  }
}
