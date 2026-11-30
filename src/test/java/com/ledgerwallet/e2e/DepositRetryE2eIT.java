package com.ledgerwallet.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.ledgerwallet.service.DepositService;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /api/v1/deposits} retries the whole idempotency transaction after a deadlock or a
 * serialization failure (FR-3.4, ADR-0006). The deposit service is a spy that fails the way Spring
 * JDBC reports PostgreSQL's SQLSTATE 40P01, then posts for real.
 */
class DepositRetryE2eIT extends E2eTestBase {

  @MockitoSpyBean DepositService deposits;
  @Autowired JsonMapper json;

  /** FR-3.4: one deadlock is retried in a fresh transaction, and the deposit posts exactly once. */
  @Test
  void retriesADeadlockAndPostsOnce() {
    UUID wallet = wallet();
    doThrow(deadlock())
        .doCallRealMethod()
        .when(deposits)
        .deposit(any(), anyLong(), any(), any(), any());
    String key = UUID.randomUUID().toString();

    post(key, wallet, 2_500).expectStatus().isCreated();

    verify(deposits, times(2)).deposit(any(), anyLong(), any(), any(), any());
    assertThat(balance(wallet)).isEqualTo(2_500);
    // The failed attempt stored nothing, so the key now replays the one real posting.
    post(key, wallet, 2_500)
        .expectStatus()
        .isCreated()
        .expectHeader()
        .valueEquals("Idempotent-Replayed", "true");
    assertThat(balance(wallet)).isEqualTo(2_500);
  }

  /**
   * FR-3.4, FR-2.6: after four failed attempts the client gets 503 {@code
   * CONCURRENCY_RETRY_EXHAUSTED}; nothing is stored, so the same key works once the contention
   * ends.
   */
  @Test
  void givesUpAfterFourAttemptsAndKeepsTheKeyUsable() {
    UUID wallet = wallet();
    doThrow(deadlock()).when(deposits).deposit(any(), anyLong(), any(), any(), any());
    String key = UUID.randomUUID().toString();

    post(key, wallet, 700)
        .expectStatus()
        .isEqualTo(503)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("CONCURRENCY_RETRY_EXHAUSTED");
    verify(deposits, times(4)).deposit(any(), anyLong(), any(), any(), any());
    assertThat(balance(wallet)).isZero();

    doCallRealMethod().when(deposits).deposit(any(), anyLong(), any(), any(), any());
    post(key, wallet, 700)
        .expectStatus()
        .isCreated()
        .expectHeader()
        .doesNotExist("Idempotent-Replayed");
    assertThat(balance(wallet)).isEqualTo(700);
  }

  private static CannotAcquireLockException deadlock() {
    return new CannotAcquireLockException(
        "deadlock detected", new SQLException("deadlock detected", "40P01"));
  }

  private RestTestClient.ResponseSpec post(String key, UUID wallet, long amount) {
    return http.post()
        .uri("/api/v1/deposits")
        .header("Idempotency-Key", key)
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("walletId", wallet, "amountMinor", amount, "currency", "INR"))
        .exchange();
  }

  private UUID wallet() {
    UUID user =
        createdId(
            http.post()
                .uri("/api/v1/users")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Retrier", "email", UUID.randomUUID() + "@example.test")));
    return createdId(
        http.post()
            .uri("/api/v1/users/{id}/wallets", user)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("currency", "INR")));
  }

  private UUID createdId(RestTestClient.RequestHeadersSpec<?> request) {
    byte[] body =
        request
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody()
            .returnResult()
            .getResponseBodyContent();
    return UUID.fromString(json.readTree(body).get("id").asString());
  }

  private long balance(UUID wallet) {
    byte[] body =
        http.get()
            .uri("/api/v1/wallets/{id}", wallet)
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody()
            .returnResult()
            .getResponseBodyContent();
    return json.readTree(body).get("balanceMinor").asLong();
  }
}
