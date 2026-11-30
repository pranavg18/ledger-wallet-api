package com.ledgerwallet.api;

import com.ledgerwallet.service.ReconciliationService;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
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
@SecurityScheme(
    name = ReconciliationController.ADMIN_TOKEN_SCHEME,
    type = SecuritySchemeType.APIKEY,
    in = SecuritySchemeIn.HEADER,
    paramName = AdminTokenFilter.HEADER)
@RestController
public class ReconciliationController {

  static final String PATH = "/api/v1/admin/reconciliation";
  static final String ADMIN_TOKEN_SCHEME = "AdminToken";

  private final ReconciliationService reconciliation;

  public ReconciliationController(ReconciliationService reconciliation) {
    this.reconciliation = reconciliation;
  }

  /** Runs every FR-5 check and returns the report. */
  @SecurityRequirement(name = ADMIN_TOKEN_SCHEME)
  @GetMapping(path = PATH, produces = MediaType.APPLICATION_JSON_VALUE)
  public ReconciliationResponse reconcile() {
    return ReconciliationResponse.from(reconciliation.reconcile());
  }
}
