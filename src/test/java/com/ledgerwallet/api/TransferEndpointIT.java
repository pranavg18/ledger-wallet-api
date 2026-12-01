package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.ledgerwallet.e2e.E2eTestBase;
import com.ledgerwallet.service.DepositService;
import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.RetryOnConcurrencyFailure;
import com.ledgerwallet.service.StoredResponseRenderer;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import tools.jackson.databind.json.JsonMapper;

/** Transfer HTTP contract, check order and idempotent response (FR-2.1 to FR-2.9, BR-3). */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "ledger.admin-token=transfer-it-admin-token")
class TransferEndpointIT extends E2eTestBase {

  @Autowired DepositService deposits;
  @Autowired IdempotencyService idempotency;
  @Autowired RetryOnConcurrencyFailure retry;
  @Autowired StoredResponseRenderer renderer;
  @Autowired JsonMapper jsonMapper;

  /** Verifies the same transaction ID is logged for creation and replay (NFR-OBS-2). */
  @Test
  void postsExactlyTwoEntriesAndReplaysTheSameResponse(CapturedOutput output) {
    UUID source = wallet("INR", 2_000);
    UUID destination = wallet("INR", 0);
    String key = UUID.randomUUID().toString();
    Map<String, Object> body = transfer(source, destination, 700, "INR");

    EntityExchangeResult<byte[]> first =
        http.post()
            .uri("/api/v1/transfers")
            .header("Idempotency-Key", key)
            .contentType(MediaType.APPLICATION_JSON)
            .body(body)
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody()
            .jsonPath("$.type")
            .isEqualTo("TRANSFER")
            .jsonPath("$.entries.length()")
            .isEqualTo(2)
            .returnResult();

    EntityExchangeResult<byte[]> replay =
        http.post()
            .uri("/api/v1/transfers")
            .header("Idempotency-Key", key)
            .contentType(MediaType.APPLICATION_JSON)
            .body(body)
            .exchange()
            .expectStatus()
            .isCreated()
            .expectHeader()
            .valueEquals("Idempotent-Replayed", "true")
            .expectBody()
            .jsonPath("$.entries.length()")
            .isEqualTo(2)
            .returnResult();

    assertThat(first.getResponseBodyContent()).isNotNull();
    assertThat(replay.getResponseBodyContent()).isEqualTo(first.getResponseBodyContent());
    String id = jsonMapper.readTree(first.getResponseBodyContent()).path("id").asString();
    String logLine = "money_request type=TRANSFER outcome=SUCCESS status=201 transactionId=" + id;
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          long count = output.getAll().lines().filter(line -> line.endsWith(logLine)).count();
          assertThat(count).isEqualTo(2);
        });

    http.get()
        .uri("/api/v1/wallets/{id}", source)
        .exchange()
        .expectBody()
        .jsonPath("$.balanceMinor")
        .isEqualTo(1_300);
    http.get()
        .uri("/api/v1/wallets/{id}", destination)
        .exchange()
        .expectBody()
        .jsonPath("$.balanceMinor")
        .isEqualTo(700);
  }

  @Test
  void reportsTransferRejectionsInFr29Order() {
    UUID source = wallet("INR", 0);
    UUID other = wallet("USD", 0);
    UUID missing = UUID.randomUUID();

    reject(transfer(source, source, 1, "INR"), "SAME_WALLET", 422);
    reject(transfer(missing, missing, 1, "INR"), "SAME_WALLET", 422);
    reject(transfer(missing, other, 1, "INR"), "WALLET_NOT_FOUND", 404);
    reject(transfer(source, other, 1, "INR"), "CURRENCY_MISMATCH", 422);
    reject(transfer(source, wallet("INR", 0), 1, "INR"), "INSUFFICIENT_FUNDS", 422);
  }

  @Test
  void rejectsUnknownRequestFields() {
    UUID source = UUID.randomUUID();
    UUID destination = UUID.randomUUID();
    http.post()
        .uri("/api/v1/transfers")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON)
        .body(
            Map.of(
                "sourceWalletId",
                source,
                "destinationWalletId",
                destination,
                "amountMinor",
                1,
                "currency",
                "INR",
                "surprise",
                true))
        .exchange()
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("VALIDATION_FAILED");
  }

  private UUID wallet(String currency, long initialBalance) {
    UUID userId =
        http.post()
            .uri("/api/v1/users")
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("name", "Transfer IT", "email", UUID.randomUUID() + "@example.test"))
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody(UserResponse.class)
            .returnResult()
            .getResponseBody()
            .id();
    UUID walletId =
        http.post()
            .uri("/api/v1/users/{userId}/wallets", userId)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("currency", currency))
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody(WalletResponse.class)
            .returnResult()
            .getResponseBody()
            .id();
    if (initialBalance > 0) {
      String key = UUID.randomUUID().toString();
      retry.execute(() ->
          idempotency.execute(
              key,
              new byte[32],
              () ->
                  renderer.renderTransaction(
                      deposits.deposit(walletId, initialBalance, currency, null, key))));
    }
    return walletId;
  }

  private void reject(Map<String, Object> body, String code, int status) {
    http.post()
        .uri("/api/v1/transfers")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .exchange()
        .expectStatus()
        .isEqualTo(status)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo(code);
  }

  private static Map<String, Object> transfer(
      UUID source, UUID destination, long amount, String currency) {
    return Map.of(
        "sourceWalletId", source,
        "destinationWalletId", destination,
        "amountMinor", amount,
        "currency", currency);
  }
}
