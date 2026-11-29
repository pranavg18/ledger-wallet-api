package com.ledgerwallet.api;

import com.ledgerwallet.service.ReconciliationService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/v1/admin/reconciliation} (FR-5, FR-5.1, FR-5.6).
 *
 * <p>{@link AdminTokenFilter} has already checked {@code X-Admin-Token} before a request gets here
 * (NFR-SEC-4, ADR-0011). The run is read-only and uses one snapshot ({@link
 * ReconciliationService}). Finding discrepancies is still a successful run, so the status is 200
 * either way; the body's {@code status} says which.
 */
@RestController
public class ReconciliationController {

  static final String PATH = "/api/v1/admin/reconciliation";

  private final ReconciliationService reconciliation;

  public ReconciliationController(ReconciliationService reconciliation) {
    this.reconciliation = reconciliation;
  }

  /** Runs every FR-5 check and returns the report. */
  @GetMapping(path = PATH, produces = MediaType.APPLICATION_JSON_VALUE)
  public ReconciliationResponse reconcile() {
    return ReconciliationResponse.from(reconciliation.reconcile());
  }
}
