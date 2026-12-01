package com.ledgerwallet.service;

import com.ledgerwallet.domain.SupportedCurrencies;
import com.ledgerwallet.repository.Clock;
import com.ledgerwallet.repository.IdGenerator;
import com.ledgerwallet.repository.WalletRepository;
import java.util.Currency;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Makes sure every supported currency has its system funding account before the service accepts
 * requests (FR-1.7).
 *
 * <p>It runs while the application context starts, after Flyway and before the web server opens its
 * port. The insert does nothing when the account exists, so restarts and two instances starting
 * together are safe ({@code wallets_user_currency_key} treats the {@code NULL} owners as equal).
 */
@Component
public class SystemAccountInitializer implements InitializingBean {

  private static final Logger LOG = LoggerFactory.getLogger(SystemAccountInitializer.class);

  private final WalletRepository wallets;
  private final SupportedCurrencies currencies;
  private final Clock clock;
  private final IdGenerator ids;

  public SystemAccountInitializer(
      WalletRepository wallets, SupportedCurrencies currencies, Clock clock, IdGenerator ids) {
    this.wallets = wallets;
    this.currencies = currencies;
    this.clock = clock;
    this.ids = ids;
  }

  @Override
  public void afterPropertiesSet() {
    for (Currency currency : currencies.all()) {
      if (wallets.insertSystemAccountIfAbsent(ids.newV4(), currency, clock.now())) {
        LOG.info("Created the system funding account for {}", currency.getCurrencyCode());
      }
    }
  }
}
