package com.ledgerwallet.api;

import com.ledgerwallet.e2e.E2eTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** With no ADMIN_TOKEN configured, every admin request is rejected: fail closed (NFR-SEC-4). */
@TestPropertySource(properties = "ledger.admin-token=")
class AdminTokenUnsetIT extends E2eTestBase {

  /** NFR-SEC-4: no header, an empty header and any value all get 401. */
  @Test
  void rejectsEveryAdminRequestWhenNoTokenIsConfigured() {
    String path = "/api/v1/admin/reconciliation";
    AdminTokenFilterIT.rejected(http.get().uri(path).exchange());
    AdminTokenFilterIT.rejected(
        http.get().uri(path).header(AdminTokenFilter.HEADER, "").exchange());
    AdminTokenFilterIT.rejected(
        http.get().uri(path).header(AdminTokenFilter.HEADER, AdminTokenFilterIT.TOKEN).exchange());
  }
}
