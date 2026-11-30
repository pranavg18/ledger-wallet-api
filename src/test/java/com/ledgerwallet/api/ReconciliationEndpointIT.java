package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.e2e.E2eTestBase;
import java.sql.Types;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code GET /api/v1/admin/reconciliation} over HTTP, as {@code ledger_app} on real PostgreSQL
 * (FR-5, FR-5.1, FR-5.6, NFR-SEC-4).
 *
 * <p>Gets its own context and fresh database (the database property appears nowhere else), so
 * BALANCED doesn't depend on what other tests wrote. The tests run in order: the stale balance
 * written by the last one would make the others report a discrepancy.
 */
@TestPropertySource(
    properties = {
      "ledger.admin-token=" + ReconciliationEndpointIT.TOKEN,
      "ledger.test-database=reconciliation-endpoint-only"
    })
@TestMethodOrder(OrderAnnotation.class)
class ReconciliationEndpointIT extends E2eTestBase {

  static final String TOKEN = "it-reconciliation-token-not-a-secret";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  @Autowired JdbcClient jdbc;

  /** FR-5.1, NFR-SEC-4: no token, or a wrong one, is 401 ADMIN_TOKEN_INVALID. */
  @Test
  @Order(1)
  void rejectsAMissingOrWrongToken() {
    unauthorized(http.get().uri(ReconciliationController.PATH).exchange());
    unauthorized(
        http.get()
            .uri(ReconciliationController.PATH)
            .header(AdminTokenFilter.HEADER, "wrong")
            .exchange());
  }

  /** FR-5.6: a clean ledger is 200 BALANCED, with every report field. */
  @Test
  @Order(2)
  void reportsBalancedForACleanLedger() {
    Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

    JsonNode body = reconcile();

    assertThat(body.get("status").asString()).isEqualTo("BALANCED");
    assertThat(body.get("discrepancies")).isEmpty();
    assertThat(body.get("totals").isArray()).isTrue();
    assertThat(body.get("counts").get("transactions").asLong()).isZero();
    assertThat(body.get("counts").get("entries").asLong()).isZero();
    Instant checkedAt = Instant.parse(body.get("checkedAt").asString());
    assertThat(checkedAt).isBetween(before, Instant.now());
  }

  /**
   * ADR-0010 §4, the contract's 406: a client that won't accept JSON gets a problem, not a report.
   */
  @Test
  @Order(3)
  void refusesAClientThatDoesNotAcceptJson() {
    http.get()
        .uri(ReconciliationController.PATH)
        .header(AdminTokenFilter.HEADER, TOKEN)
        .accept(MediaType.TEXT_PLAIN)
        .exchange()
        .expectStatus()
        .isEqualTo(406);
  }

  /**
   * FR-5 stimulus 2, FR-5.4: a cached balance changed behind the ledger's back is reported, with
   * the sum of entries as expected and the cached balance as actual. FR-5.1: nothing is written, so
   * the next run reports the same.
   */
  @Test
  @Order(4)
  void reportsAStaleCachedBalanceWithoutChangingIt() {
    UUID wallet = walletWithCachedBalanceButNoEntries(250);

    JsonNode first = reconcile();
    JsonNode second = reconcile();

    assertThat(first.get("status").asString()).isEqualTo("DISCREPANCY");
    assertThat(first.get("discrepancies").toString())
        .isEqualTo(
            "[{\"type\":\"BALANCE_MISMATCH\",\"id\":\""
                + wallet
                + "\",\"expectedMinor\":0,\"actualMinor\":250}]");
    assertThat(second.get("discrepancies")).isEqualTo(first.get("discrepancies"));
    assertThat(second.get("counts")).isEqualTo(first.get("counts"));
    assertThat(
            jdbc.sql("SELECT balance_minor FROM wallets WHERE id = :id")
                .param("id", wallet)
                .query(Long.class)
                .single())
        .isEqualTo(250);
  }

  private JsonNode reconcile() {
    String body =
        http.get()
            .uri(ReconciliationController.PATH)
            .header(AdminTokenFilter.HEADER, TOKEN)
            .exchange()
            .expectStatus()
            .isOk()
            .expectHeader()
            .contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
            .expectBody(String.class)
            .returnResult()
            .getResponseBody();
    assertThat(body).isNotNull();
    return JSON.readTree(body);
  }

  private static void unauthorized(
      org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec response) {
    response
        .expectStatus()
        .isUnauthorized()
        .expectHeader()
        .exists(HttpHeaders.WWW_AUTHENTICATE)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("ADMIN_TOKEN_INVALID");
  }

  /** A user wallet whose cached balance was set directly, the way a DBA could. */
  private UUID walletWithCachedBalanceButNoEntries(long balance) {
    UUID user = UUID.randomUUID();
    jdbc.sql("INSERT INTO users (id, name, email, created_at) VALUES (:id, 'Recon', :email, now())")
        .param("id", user)
        .param("email", user + "@example.test")
        .update();
    UUID wallet = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO wallets (id, user_id, currency, balance_minor, created_at)"
                + " VALUES (:id, :userId, 'INR', 0, now())")
        .param("id", wallet)
        .param("userId", user, Types.OTHER)
        .update();
    jdbc.sql("UPDATE wallets SET balance_minor = :balance WHERE id = :id")
        .param("balance", balance)
        .param("id", wallet)
        .update();
    return wallet;
  }
}
