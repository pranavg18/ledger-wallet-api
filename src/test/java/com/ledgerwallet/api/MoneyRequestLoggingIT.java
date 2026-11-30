package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.e2e.E2eTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

/** Verifies that request logging wraps the admin filter on the real HTTP path (NFR-OBS-2). */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "ledger.admin-token=logging-it-configured-token")
class MoneyRequestLoggingIT extends E2eTestBase {

  @Test
  void logsAnAdminRejectionWithoutRequestData(CapturedOutput output) {
    String token = "logging-it-rejected-token";
    String key = "logging-it-request-key";
    String body = "logging-it-request-body";

    http.post()
        .uri("/api/v1/transactions/{id}/reversals", UUID.randomUUID())
        .header("X-Admin-Token", token)
        .header("Idempotency-Key", key)
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .exchange()
        .expectStatus()
        .isUnauthorized()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("ADMIN_TOKEN_INVALID");

    assertThat(output.getAll())
        .contains("money_request type=REVERSAL outcome=REJECTED status=401 transactionId=-")
        .doesNotContain(token, key, body);
  }
}
