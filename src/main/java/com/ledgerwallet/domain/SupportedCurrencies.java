package com.ledgerwallet.domain;

import java.util.Collection;
import java.util.Currency;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The currencies wallets may hold (FR-1.2, A-2): ISO 4217 codes from configuration, initially INR,
 * USD and EUR. Each has one system funding account (FR-1.7).
 */
public final class SupportedCurrencies {

  private final Set<Currency> currencies;
  private final List<Currency> ordered;

  /**
   * @param codes ISO 4217 codes; each must have a minor unit, because amounts are integer minor
   *     units (ADR-0004)
   * @throws IllegalArgumentException if the list is empty or a code is unknown or has no minor
   *     unit, so a bad configuration stops startup
   */
  public SupportedCurrencies(Collection<String> codes) {
    Objects.requireNonNull(codes, "codes");
    Set<Currency> parsed = new LinkedHashSet<>();
    for (String code : codes) {
      Currency currency = Currency.getInstance(code.strip());
      if (currency.getDefaultFractionDigits() < 0) {
        throw new IllegalArgumentException(code + " has no minor unit");
      }
      parsed.add(currency);
    }
    if (parsed.isEmpty()) {
      throw new IllegalArgumentException("at least one currency must be supported");
    }
    this.currencies = Set.copyOf(parsed);
    this.ordered = List.copyOf(parsed);
  }

  /** Returns the supported currencies, in configuration order. */
  public List<Currency> all() {
    return ordered;
  }

  /**
   * Returns the supported currency for {@code code}.
   *
   * @param field the request field the code came from, for the error pointer
   * @throws DomainException {@code VALIDATION_FAILED} on {@code field} if the code isn't supported
   *     (FR-1.2: an invalid or unsupported currency is a 400)
   */
  public Currency require(String code, String field) {
    for (Currency currency : currencies) {
      if (currency.getCurrencyCode().equals(code)) {
        return currency;
      }
    }
    throw new DomainException(
        ErrorCode.VALIDATION_FAILED,
        "The request has 1 invalid input.",
        List.of(new FieldViolation(field, "must be a supported currency")));
  }
}
