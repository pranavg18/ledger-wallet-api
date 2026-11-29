package com.ledgerwallet.api;

import com.ledgerwallet.e2e.E2eTestBase;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** FR-2.2: the key interceptor protects each money-moving HTTP route before its handler runs. */
@TestPropertySource(properties = "ledger.admin-token=" + IdempotencyKeyInterceptorIT.ADMIN_TOKEN)
class IdempotencyKeyInterceptorIT extends E2eTestBase {

  static final String ADMIN_TOKEN = "idempotency-interceptor-it-admin-token";
  private static final String DEPOSIT = "/api/v1/deposits";
  private static final String TRANSFER = "/api/v1/transfers";
  private static final String REVERSAL =
      "/api/v1/transactions/00000000-0000-0000-0000-000000000001/reversals";
  private static final String KEY = "valid-test-key";

  /** FR-2.2: absent keys are rejected on deposit and transfer routes before a handler runs. */
  @Test
  void rejectsMissingKeysOnDepositAndTransferRoutes() {
    assertMissingKey(http.post().uri(DEPOSIT).contentType(MediaType.APPLICATION_JSON).exchange());
    assertMissingKey(http.post().uri(TRANSFER).contentType(MediaType.APPLICATION_JSON).exchange());
  }

  /** FR-2.2, FR-4.2: reversal checks its admin token first, then requires an idempotency key. */
  @Test
  void rejectsMissingKeyOnAuthorisedReversalRoute() {
    assertMissingKey(
        http.post()
            .uri(REVERSAL)
            .header(AdminTokenFilter.HEADER, ADMIN_TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .exchange());
  }

  /** FR-2.2: a validated key reaches every money-moving handler as one request attribute. */
  @Test
  void passesAValidKeyToEveryMoneyMovingRoute() {
    assertValidKey(
        http.post().uri(DEPOSIT).header(IdempotencyKeyInterceptor.HEADER, KEY).exchange());
    assertValidationRunsAfterKey(
        http.post()
            .uri(TRANSFER)
            .header(IdempotencyKeyInterceptor.HEADER, KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of())
            .exchange());
    assertValidKey(
        http.post()
            .uri(REVERSAL)
            .header(AdminTokenFilter.HEADER, ADMIN_TOKEN)
            .header(IdempotencyKeyInterceptor.HEADER, KEY)
            .exchange());
  }

  private static void assertMissingKey(RestTestClient.ResponseSpec response) {
    response
        .expectStatus()
        .isBadRequest()
        .expectHeader()
        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("IDEMPOTENCY_KEY_MISSING");
  }

  private static void assertValidKey(RestTestClient.ResponseSpec response) {
    response
        .expectStatus()
        .isOk()
        .expectHeader()
        .contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
        .expectBody()
        .jsonPath("$.key")
        .isEqualTo(KEY);
  }

  private static void assertValidationRunsAfterKey(RestTestClient.ResponseSpec response) {
    response
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("VALIDATION_FAILED");
  }

  /** Registers probes on the deposit and reversal paths until the business endpoints land. */
  @TestConfiguration(proxyBeanMethods = false)
  static class TestEndpoints {

    @Bean
    IdempotencyProbeController idempotencyProbeController() {
      return new IdempotencyProbeController();
    }
  }

  /**
   * Test-only endpoints ensure MVC registration is covered without standing in for business logic.
   */
  @RestController
  static class IdempotencyProbeController {

    @PostMapping(path = DEPOSIT, produces = MediaType.APPLICATION_JSON_VALUE)
    Map<String, String> deposit(HttpServletRequest request) {
      return response(request);
    }

    @PostMapping(path = REVERSAL, produces = MediaType.APPLICATION_JSON_VALUE)
    Map<String, String> reversal(HttpServletRequest request) {
      return response(request);
    }

    private static Map<String, String> response(HttpServletRequest request) {
      return Map.of(
          "key", (String) request.getAttribute(IdempotencyKeyInterceptor.REQUEST_ATTRIBUTE));
    }
  }
}
