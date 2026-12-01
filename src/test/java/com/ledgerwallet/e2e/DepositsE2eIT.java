package com.ledgerwallet.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.TransactionType;
import com.ledgerwallet.repository.LedgerRepository;
import com.ledgerwallet.repository.WalletRepository;
import java.util.Currency;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /api/v1/deposits} over real HTTP: the posting, idempotent replay of successes and
 * stored rejections, the FR-2.9 check order, and the money-request log line (FR-1.6, FR-2.2 to
 * FR-2.6, FR-1.5, NFR-OBS-2, TQ-3).
 */
@ExtendWith(OutputCaptureExtension.class)
class DepositsE2eIT extends E2eTestBase {

  @Autowired WalletRepository wallets;
  @Autowired LedgerRepository ledger;
  @Autowired JsonMapper json;

  /**
   * FR-1.6, FR-2.3, NFR-INT-4: a deposit debits the system account and credits the wallet, and the
   * same key replays the same bytes without posting again.
   */
  @Test
  void depositsOnceAndReplaysTheSameResponse(CapturedOutput output) {
    UUID wallet = wallet("INR");
    UUID system = wallets.findSystemAccount(Currency.getInstance("INR")).orElseThrow().id();
    String key = UUID.randomUUID().toString();
    Map<String, Object> body = deposit(wallet, 10_000, "INR");
    body.put("description", "Salary");

    byte[] first =
        post(key, body)
            .expectStatus()
            .isCreated()
            .expectHeader()
            .doesNotExist("Idempotent-Replayed")
            .expectBody()
            .returnResult()
            .getResponseBodyContent();
    byte[] replay =
        post(key, body)
            .expectStatus()
            .isCreated()
            .expectHeader()
            .valueEquals("Idempotent-Replayed", "true")
            .expectBody()
            .returnResult()
            .getResponseBodyContent();

    assertThat(replay).isEqualTo(first);
    JsonNode tx = json.readTree(first);
    assertThat(tx.get("type").asString()).isEqualTo("DEPOSIT");
    assertThat(tx.get("description").asString()).isEqualTo("Salary");
    assertThat(tx.get("entries")).hasSize(2);
    for (JsonNode entry : tx.get("entries")) {
      boolean systemSide = entry.get("walletId").asString().equals(system.toString());
      assertThat(entry.get("systemAccount").asBoolean()).isEqualTo(systemSide);
      assertThat(entry.get("amountMinor").asLong()).isEqualTo(systemSide ? -10_000 : 10_000);
    }
    assertThat(balance(wallet)).isEqualTo(10_000);
    // NFR-OBS-2: both the original and the replay log the posted transaction's id.
    String logged =
        "money_request type=DEPOSIT outcome=SUCCESS status=201 transactionId="
            + tx.get("id").asString();
    assertThat(output.getOut().split(logged, -1)).hasSize(3);
  }

  /**
   * FR-4.5: a deposit made over HTTP stores its type, description and the request's Idempotency-Key
   * with the transaction, and each entry its wallet, signed amount and currency.
   */
  @Test
  void storesTheRequestsKeyWithTheTransaction() {
    UUID wallet = wallet("INR");
    String key = UUID.randomUUID().toString();
    Map<String, Object> body = deposit(wallet, 1_234, "INR");
    body.put("description", "Pocket money");

    byte[] created =
        post(key, body)
            .expectStatus()
            .isCreated()
            .expectBody()
            .returnResult()
            .getResponseBodyContent();
    UUID id = UUID.fromString(json.readTree(created).get("id").asString());

    LedgerTransaction stored = ledger.findTransaction(id).orElseThrow();
    assertThat(stored.idempotencyKey()).isEqualTo(key);
    assertThat(stored.type()).isEqualTo(TransactionType.DEPOSIT);
    assertThat(stored.description()).isEqualTo("Pocket money");
    assertThat(stored.entries())
        .anySatisfy(entry -> {
          assertThat(entry.walletId()).isEqualTo(wallet);
          assertThat(entry.amount().minorUnits()).isEqualTo(1_234);
          assertThat(entry.amount().currency().getCurrencyCode()).isEqualTo("INR");
        });
  }

  /** FR-2.2: the shared E2E helper can now fund a wallet over HTTP. */
  @Test
  void theFundedWalletHelperWorks() {
    assertThat(balance(fundedWallet(4_200))).isEqualTo(4_200);
  }

  /**
   * FR-2.9, FR-1.7, ADR-0010 §4: input errors are 400 before any wallet is read; then an unknown
   * wallet or a system account is 404, and a currency other than the wallet's is 422.
   */
  @Test
  void rejectsBadDepositsInTheSrsOrder() {
    UUID wallet = wallet("INR");
    UUID system = wallets.findSystemAccount(Currency.getInstance("INR")).orElseThrow().id();

    rejected(deposit(wallet, 0, "INR"), 400, "VALIDATION_FAILED", "#/amountMinor");
    rejected(deposit(wallet, 1_000_000_000_001L, "INR"), 400, "VALIDATION_FAILED", "#/amountMinor");
    rejected(deposit(wallet, 1, "inr"), 400, "VALIDATION_FAILED", "#/currency");
    rejected(deposit(UUID.randomUUID(), 1, "QQQ"), 400, "VALIDATION_FAILED", "#/currency");
    rejected(deposit(UUID.randomUUID(), 1, "INR"), 404, "WALLET_NOT_FOUND", null);
    rejected(deposit(system, 1, "INR"), 404, "WALLET_NOT_FOUND", null);
    rejected(deposit(wallet, 1, "USD"), 422, "CURRENCY_MISMATCH", null);
    rejected(deposit(wallet, 1, "JPY"), 422, "CURRENCY_MISMATCH", null);
    assertThat(balance(wallet)).isZero();
  }

  /** FR-2.2: the key is checked before the body, and a missing one is never stored. */
  @Test
  void requiresAnIdempotencyKey() {
    http.post()
        .uri("/api/v1/deposits")
        .contentType(MediaType.APPLICATION_JSON)
        .body(deposit(wallet("INR"), 1, "INR"))
        .exchange()
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("IDEMPOTENCY_KEY_MISSING")
        .jsonPath("$.errors")
        .doesNotExist();
  }

  /**
   * FR-2.6: a business rejection is stored with its key and replayed, even after the wallet would
   * accept the request; FR-2.4: the same key with another body is 422 and posts nothing.
   */
  @Test
  void storesRejectionsAndRefusesAReusedKey() {
    UUID wallet = wallet("INR");
    String key = UUID.randomUUID().toString();
    Map<String, Object> mismatch = deposit(wallet, 500, "USD");

    EntityExchangeResult<byte[]> first =
        post(key, mismatch).expectStatus().isEqualTo(422).expectBody().returnResult();
    EntityExchangeResult<byte[]> replay =
        post(key, mismatch)
            .expectStatus()
            .isEqualTo(422)
            .expectHeader()
            .valueEquals("Idempotent-Replayed", "true")
            .expectBody()
            .returnResult();
    assertThat(replay.getResponseBodyContent()).isEqualTo(first.getResponseBodyContent());

    post(key, deposit(wallet, 500, "INR"))
        .expectStatus()
        .isEqualTo(422)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("IDEMPOTENCY_KEY_REUSED");
    assertThat(balance(wallet)).isZero();
  }

  /** FR-1.5: the statement pages over entries that deposits posted, newest first. */
  @Test
  void pagesAStatementOfPostedDeposits() {
    UUID wallet = wallet("INR");
    for (long amount : new long[] {100, 200, 300}) {
      post(UUID.randomUUID().toString(), deposit(wallet, amount, "INR")).expectStatus().isCreated();
    }

    JsonNode page =
        json.readTree(
            http.get()
                .uri("/api/v1/wallets/{id}/entries?limit=2", wallet)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseBodyContent());
    assertThat(page.get("items"))
        .extracting(item -> item.get("amountMinor").asLong())
        .containsExactly(300L, 200L);
    String cursor = page.get("nextCursor").asString();

    JsonNode last =
        json.readTree(
            http.get()
                .uri("/api/v1/wallets/{id}/entries?limit=2&cursor={c}", wallet, cursor)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseBodyContent());
    assertThat(last.get("items"))
        .extracting(item -> item.get("amountMinor").asLong())
        .containsExactly(100L);
    assertThat(last.get("nextCursor").isNull()).isTrue();
  }

  private RestTestClient.ResponseSpec post(String key, Map<String, Object> body) {
    return http.post()
        .uri("/api/v1/deposits")
        .header("Idempotency-Key", key)
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .exchange();
  }

  private void rejected(Map<String, Object> body, int status, String code, String pointer) {
    var expect =
        post(UUID.randomUUID().toString(), body)
            .expectStatus()
            .isEqualTo(status)
            .expectBody()
            .jsonPath("$.code")
            .isEqualTo(code);
    if (pointer != null) {
      expect.jsonPath("$.errors[0].pointer").isEqualTo(pointer);
    }
  }

  private static Map<String, Object> deposit(UUID wallet, long amount, String currency) {
    Map<String, Object> body = new HashMap<>();
    body.put("walletId", wallet);
    body.put("amountMinor", amount);
    body.put("currency", currency);
    return body;
  }

  private UUID wallet(String currency) {
    UUID user =
        UUID.fromString(
            json.readTree(
                    http.post()
                        .uri("/api/v1/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(
                            Map.of(
                                "name", "Depositor", "email", UUID.randomUUID() + "@example.test"))
                        .exchange()
                        .expectStatus()
                        .isCreated()
                        .expectBody()
                        .returnResult()
                        .getResponseBodyContent())
                .get("id")
                .asString());
    return UUID.fromString(
        json.readTree(
                http.post()
                    .uri("/api/v1/users/{id}/wallets", user)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("currency", currency))
                    .exchange()
                    .expectStatus()
                    .isCreated()
                    .expectBody()
                    .returnResult()
                    .getResponseBodyContent())
            .get("id")
            .asString());
  }

  private long balance(UUID wallet) {
    return json.readTree(
            http.get()
                .uri("/api/v1/wallets/{id}", wallet)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseBodyContent())
        .get("balanceMinor")
        .asLong();
  }
}
