package com.ledgerwallet.service;

import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.repository.ReconciliationQueries.CurrencyTotal;
import com.ledgerwallet.repository.ReconciliationQueries.LedgerCounts;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * The FR-5.6 reconciliation report: {@code status}, {@code checkedAt}, counts, per-currency debit
 * and credit totals, and every discrepancy found. The shape matches {@code ReconciliationReport} in
 * {@code docs/openapi.yaml}.
 *
 * @param status {@code BALANCED} exactly when {@code discrepancies} is empty
 * @param checkedAt when the run started, from the clock
 * @param counts transactions, entries and wallets in the snapshot
 * @param totals per currency, both non-negative; equal for every currency when balanced
 * @param discrepancies in check order: FR-5.2, FR-5.3, FR-5.4, then FR-5.5 per wallet
 */
public record ReconciliationReport(
    Status status,
    Instant checkedAt,
    Counts counts,
    List<Total> totals,
    List<Discrepancy> discrepancies) {

  /** The overall result (FR-5.6). */
  public enum Status {
    BALANCED,
    DISCREPANCY
  }

  /** Row counts from the reconciliation snapshot (FR-5.6). */
  public record Counts(long transactions, long entries, long wallets) {}

  /** Non-negative debit and credit totals for one currency (FR-5.6). */
  public record Total(String currency, long debitsMinor, long creditsMinor) {}

  /**
   * Validates the report.
   *
   * @throws IllegalArgumentException if {@code status} contradicts the discrepancies
   */
  public ReconciliationReport {
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(checkedAt, "checkedAt");
    Objects.requireNonNull(counts, "counts");
    totals = List.copyOf(totals);
    discrepancies = List.copyOf(discrepancies);
    if ((status == Status.BALANCED) != discrepancies.isEmpty()) {
      throw new IllegalArgumentException("status must be BALANCED exactly when nothing was found");
    }
  }

  /** Builds a report whose status follows from the discrepancies. */
  public static ReconciliationReport of(
      Instant checkedAt,
      LedgerCounts counts,
      List<CurrencyTotal> totals,
      List<Discrepancy> discrepancies) {
    return new ReconciliationReport(
        discrepancies.isEmpty() ? Status.BALANCED : Status.DISCREPANCY,
        checkedAt,
        new Counts(counts.transactions(), counts.entries(), counts.wallets()),
        totals.stream()
            .map(total -> new Total(total.currency(), total.debitsMinor(), total.creditsMinor()))
            .toList(),
        discrepancies);
  }
}
