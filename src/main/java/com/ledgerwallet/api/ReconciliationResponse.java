package com.ledgerwallet.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.domain.DiscrepancyType;
import com.ledgerwallet.service.ReconciliationReport;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * The JSON body of {@code GET /api/v1/admin/reconciliation}: {@code ReconciliationReport} in {@code
 * docs/openapi.yaml} (FR-5.6, ADR-0010 §5).
 *
 * <p>Money discrepancies carry only {@code expectedMinor} and {@code actualMinor}, and a broken
 * chain only {@code expected} and {@code actual}, as the contract's two {@code oneOf} shapes say.
 * The other pair is left out of the JSON, not sent as {@code null}.
 *
 * @param status {@code BALANCED} or {@code DISCREPANCY}
 * @param checkedAt when the run started, in UTC, to the microsecond
 * @param counts transactions, entries and wallets in the snapshot
 * @param totals per currency, in currency order
 * @param discrepancies in check order (FR-5.2 to FR-5.5)
 */
@Schema(requiredProperties = {"status", "checkedAt", "counts", "totals", "discrepancies"})
public record ReconciliationResponse(
    ReconciliationReport.Status status,
    Instant checkedAt,
    Counts counts,
    List<Total> totals,
    List<DiscrepancyBody> discrepancies) {

  /** Builds the body from the service's report. */
  public static ReconciliationResponse from(ReconciliationReport report) {
    return new ReconciliationResponse(
        report.status(),
        report.checkedAt(),
        new Counts(
            report.counts().transactions(), report.counts().entries(), report.counts().wallets()),
        report.totals().stream().map(Total::from).toList(),
        report.discrepancies().stream().map(DiscrepancyBody::from).toList());
  }

  /** Row counts (FR-5.6). */
  @Schema(requiredProperties = {"transactions", "entries", "wallets"})
  public record Counts(
      @Schema(minimum = "0") long transactions,
      @Schema(minimum = "0") long entries,
      @Schema(minimum = "0") long wallets) {}

  /** One currency's debits and credits, both as non-negative minor units (FR-5.2). */
  @Schema(requiredProperties = {"currency", "debitsMinor", "creditsMinor"})
  public record Total(
      @Schema(pattern = "^[A-Z]{3}$") String currency,
      @Schema(minimum = "0") long debitsMinor,
      @Schema(minimum = "0") long creditsMinor) {

    static Total from(ReconciliationReport.Total total) {
      return new Total(total.currency(), total.debitsMinor(), total.creditsMinor());
    }
  }

  /** One discrepancy, in the shape for its type (ADR-0010 §5). */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record DiscrepancyBody(
      DiscrepancyType type,
      String id,
      Long expectedMinor,
      Long actualMinor,
      String expected,
      String actual) {

    static DiscrepancyBody from(Discrepancy d) {
      return new DiscrepancyBody(
          d.type(), d.id(), d.expectedMinor(), d.actualMinor(), d.expected(), d.actual());
    }
  }
}
