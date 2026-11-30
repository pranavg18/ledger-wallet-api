package com.ledgerwallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Currency;
import java.util.List;
import org.junit.jupiter.api.Test;

/** FR-1.2: wallets only in the configured ISO 4217 currencies. */
class SupportedCurrenciesTest {

  private final SupportedCurrencies currencies =
      new SupportedCurrencies(List.of("INR", "USD", "EUR"));

  @Test
  void acceptsAConfiguredCurrency() {
    assertThat(currencies.require("USD", "currency")).isEqualTo(Currency.getInstance("USD"));
    assertThat(currencies.all())
        .extracting(Currency::getCurrencyCode)
        .containsExactly("INR", "USD", "EUR");
  }

  /** A valid ISO code that isn't configured is a 400 on the field, like an invalid one. */
  @Test
  void rejectsAnUnsupportedCurrencyOnItsField() {
    assertThatThrownBy(() -> currencies.require("GBP", "currency"))
        .isInstanceOfSatisfying(
            DomainException.class,
            e -> {
              assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
              assertThat(e.violations())
                  .extracting(FieldViolation::field)
                  .containsExactly("currency");
            });
  }

  /** ADR-0004: amounts are minor units, so a currency without one can't be configured. */
  @Test
  void refusesABadConfiguration() {
    assertThatThrownBy(() -> new SupportedCurrencies(List.of("XAU")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SupportedCurrencies(List.of("ZZZ")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SupportedCurrencies(List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
