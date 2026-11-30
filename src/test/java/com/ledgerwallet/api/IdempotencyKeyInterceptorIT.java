package com.ledgerwallet.api;

import com.ledgerwallet.e2e.E2eTestBase;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/** FR-2.2: the key interceptor protects every money-moving HTTP route. */
@TestPropertySource(properties = "ledger.admin-token=" + IdempotencyKeyInterceptorIT.ADMIN_TOKEN)
class IdempotencyKeyInterceptorIT extends E2eTestBase {

  static final String ADMIN_TOKEN = "idempotency-interceptor-it-admin-token";
  private static final String DEPOSIT = "/api/v1/deposits";
  private static final String TRANSFER = "/api/v1/transfers";
  private static final String REVERSAL =
      "/api/v1/transactions/00000000-0000-0000-0000-000000000001/reversals";
  private static final String KEY = "valid-test-key";

  /** FR-2.2: absent keys are rejected on deposit and transfer routes before body validation. */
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

  /** FR-2.2, FR-2.3: a valid key reaches the real deposit route and replays the stored response. */
  @Test
  void passesAValidKeyToEveryMoneyMovingRoute() {
    UUID userId =
        http.post()
            .uri("/api/v1/users")
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("name", "Interceptor test", "email", UUID.randomUUID() + "@example.test"))
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody(UserResponse.class)
            .returnResult()
            .getResponseBody()
            .id();
    UUID walletId =
        http.post()
            .uri("/api/v1/users/{id}/wallets", userId)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("currency", "INR"))
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody(WalletResponse.class)
            .returnResult()
            .getResponseBody()
            .id();
    Map<String, Object> deposit =
        Map.of("walletId", walletId, "amountMinor", 100, "currency", "INR");

    var first =
        http.post()
            .uri(DEPOSIT)
            .header(IdempotencyKeyInterceptor.HEADER, KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .body(deposit)
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody()
            .returnResult();
    var replay =
        http.post()
            .uri(DEPOSIT)
            .header(IdempotencyKeyInterceptor.HEADER, KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .body(deposit)
            .exchange()
            .expectStatus()
            .isCreated()
            .expectHeader()
            .valueEquals("Idempotent-Replayed", "true")
            .expectBody()
            .returnResult();
    org.assertj.core.api.Assertions.assertThat(replay.getResponseBodyContent())
        .isEqualTo(first.getResponseBodyContent());

    assertValidationRunsAfterKey(
        http.post()
            .uri(TRANSFER)
            .header(IdempotencyKeyInterceptor.HEADER, KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of())
            .exchange());
    assertValidationRunsAfterKey(
        http.post()
            .uri(REVERSAL)
            .header(AdminTokenFilter.HEADER, ADMIN_TOKEN)
            .header(IdempotencyKeyInterceptor.HEADER, KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of())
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

  private static void assertValidationRunsAfterKey(RestTestClient.ResponseSpec response) {
    response
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("VALIDATION_FAILED");
  }
}
