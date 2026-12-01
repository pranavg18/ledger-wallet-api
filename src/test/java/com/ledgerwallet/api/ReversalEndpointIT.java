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

/** Admin reversals preserve the ledger and obey the FR-4.2 to FR-4.4 contract. */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "ledger.admin-token=reversal-it-admin-token")
class ReversalEndpointIT extends E2eTestBase {

  private static final String ADMIN_TOKEN = "reversal-it-admin-token";

  @Autowired DepositService deposits;
  @Autowired IdempotencyService idempotency;
  @Autowired RetryOnConcurrencyFailure retry;
  @Autowired StoredResponseRenderer renderer;
  @Autowired JsonMapper jsonMapper;

  /**
   * Verifies replay returns the original response bytes (FR-2.3) and logs the same ID (NFR-OBS-2).
   */
  @Test
  void reversesEntriesAndKeepsTheOriginalReadable(CapturedOutput output) {
    UUID wallet = wallet("INR", 1_000);
    UUID originalId = deposit(wallet, 300);
    String key = UUID.randomUUID().toString();

    EntityExchangeResult<byte[]> first =
        reverse(originalId, "correcting duplicate", key)
            .expectStatus()
            .isCreated()
            .expectBody()
            .jsonPath("$.type")
            .isEqualTo("REVERSAL")
            .jsonPath("$.reversesTransactionId")
            .isEqualTo(originalId.toString())
            .jsonPath("$.entries.length()")
            .isEqualTo(2)
            .jsonPath("$.entries[0].systemAccount")
            .isEqualTo(true)
            .returnResult();
    EntityExchangeResult<byte[]> replay =
        reverse(originalId, "correcting duplicate", key)
            .expectStatus()
            .isCreated()
            .expectHeader()
            .valueEquals("Idempotent-Replayed", "true")
            .expectBody()
            .returnResult();
    assertThat(replay.getResponseBodyContent()).isEqualTo(first.getResponseBodyContent());
    String id = jsonMapper.readTree(first.getResponseBodyContent()).path("id").asString();
    String logLine = "money_request type=REVERSAL outcome=SUCCESS status=201 transactionId=" + id;
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          long count = output.getAll().lines().filter(line -> line.endsWith(logLine)).count();
          assertThat(count).isEqualTo(2);
        });

    http.get()
        .uri("/api/v1/transactions/{id}", originalId)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("DEPOSIT");
    http.get()
        .uri("/api/v1/wallets/{id}", wallet)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.balanceMinor")
        .isEqualTo(1_000);
  }

  @Test
  void requiresAdminTokenBeforeKeyAndBody() {
    http.post()
        .uri("/api/v1/transactions/{id}/reversals", UUID.randomUUID())
        .contentType(MediaType.APPLICATION_JSON)
        .body("{ malformed")
        .exchange()
        .expectStatus()
        .isUnauthorized()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("ADMIN_TOKEN_INVALID");
  }

  @Test
  void requiresANonemptyReason() {
    UUID original = deposit(wallet("INR", 100), 1);
    http.post()
        .uri("/api/v1/transactions/{id}/reversals", original)
        .header(AdminTokenFilter.HEADER, ADMIN_TOKEN)
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of())
        .exchange()
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("VALIDATION_FAILED");
  }

  @Test
  void rejectsSecondReversalAndReversalOfAReversal() {
    UUID wallet = wallet("INR", 500);
    UUID original = deposit(wallet, 100);
    UUID reversal =
        reverse(original, "first reversal", UUID.randomUUID().toString())
            .expectStatus()
            .isCreated()
            .expectBody(TransactionResponse.class)
            .returnResult()
            .getResponseBody()
            .id();

    reject(original, "second reversal", 409, "ALREADY_REVERSED");
    reject(reversal, "invalid reversal", 422, "CANNOT_REVERSE_REVERSAL");
  }

  @Test
  void checksInsufficientFundsAfterReversalEligibility() {
    UUID source = wallet("INR", 1_000);
    UUID destination = wallet("INR", 0);
    UUID drainTo = wallet("INR", 0);
    UUID originalTransfer = transfer(source, destination, 400);
    transfer(destination, drainTo, 400);

    reject(originalTransfer, "money already spent", 422, "INSUFFICIENT_FUNDS");
  }

  private UUID wallet(String currency, long initialDeposit) {
    UUID userId =
        http.post()
            .uri("/api/v1/users")
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("name", "Reversal IT", "email", UUID.randomUUID() + "@example.test"))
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
            .body(Map.of("currency", currency))
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody(WalletResponse.class)
            .returnResult()
            .getResponseBody()
            .id();
    if (initialDeposit > 0) deposit(walletId, initialDeposit);
    return walletId;
  }

  private UUID deposit(UUID walletId, long amount) {
    String key = UUID.randomUUID().toString();
    var result =
        retry.execute(() ->
            idempotency.execute(
                key,
                new byte[32],
                () ->
                    renderer.renderTransaction(
                        deposits.deposit(walletId, amount, "INR", null, key))));
    var response = jsonMapper.readValue(result.response().body(), TransactionResponse.class);
    return response.id();
  }

  private UUID transfer(UUID source, UUID destination, long amount) {
    var response =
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
                    amount,
                    "currency",
                    "INR"))
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody(TransactionResponse.class)
            .returnResult()
            .getResponseBody();
    return response.id();
  }

  private org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec reverse(
      UUID transactionId, String reason, String key) {
    return http.post()
        .uri("/api/v1/transactions/{id}/reversals", transactionId)
        .header(AdminTokenFilter.HEADER, ADMIN_TOKEN)
        .header("Idempotency-Key", key)
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("reason", reason))
        .exchange();
  }

  private void reject(UUID id, String reason, int status, String code) {
    reverse(id, reason, UUID.randomUUID().toString())
        .expectStatus()
        .isEqualTo(status)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo(code);
  }
}
