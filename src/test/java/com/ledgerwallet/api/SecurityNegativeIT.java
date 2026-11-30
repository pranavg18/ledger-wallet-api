package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.e2e.E2eTestBase;
import com.ledgerwallet.service.DepositService;
import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.RetryOnConcurrencyFailure;
import com.ledgerwallet.service.StoredResponseRenderer;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * The T3.13 security and negative suite: hostile and malformed input is rejected before it can
 * change anything (TQ-9, TQ-4, NFR-SEC-1, NFR-SEC-2, NFR-SEC-4, NFR-SEC-6).
 *
 * <p>Every test that sends bad input snapshots the database first and checks afterwards that the
 * counts of users, wallets, transactions, entries and idempotency records, and every wallet
 * balance, are unchanged. The API has no endpoint that edits a row in place, so any accepted write
 * would change one of these. The feature owners' own ITs cover the cases specific to their
 * endpoints (invalid emails, currencies, statement parameters, the reversal check order). This
 * class covers the parts that cut across every endpoint.
 *
 * <p>Gets its own context and fresh database (the database property appears nowhere else), so the
 * snapshots only ever see this class's data.
 */
@TestPropertySource(
    properties = {
      "ledger.admin-token=" + SecurityNegativeIT.TOKEN,
      "ledger.test-database=security-negative-only"
    })
class SecurityNegativeIT extends E2eTestBase {

  static final String TOKEN = "it-security-token-not-a-secret";

  /** Classic probes. Each is invalid where it is sent, so it must be rejected, never run. */
  private static final List<String> SQL_INJECTION_PROBES =
      List.of(
          "' OR '1'='1",
          "1; DROP TABLE ledger_entries; --",
          "x' UNION SELECT hmac FROM ledger_entries --",
          "00000000-0000-0000-0000-000000000000' --");

  @Autowired JdbcClient jdbc;
  @Autowired DepositService deposits;
  @Autowired IdempotencyService idempotency;
  @Autowired RetryOnConcurrencyFailure retry;
  @Autowired StoredResponseRenderer renderer;

  private UUID source;
  private UUID destination;
  private UUID transaction;

  @BeforeEach
  void fundTwoWallets() {
    source = wallet();
    destination = wallet();
    transaction = deposit(source, 5_000);
  }

  /**
   * NFR-SEC-2: zero, negative, fractional, quoted, oversized, overflowing, exponent, boolean, null
   * and missing amounts are each 400 VALIDATION_FAILED on {@code amountMinor}. No count or balance
   * changes.
   */
  @Test
  void rejectsEveryInvalidAmount() {
    Snapshot before = snapshot();
    for (String amount :
        List.of(
            "0",
            "-1",
            "10.5",
            "\"100\"",
            "1000000000001",
            "9223372036854775808",
            "1e3",
            "true",
            "null")) {
      rejected(transfer("{" + ids() + ",\"amountMinor\":" + amount + ",\"currency\":\"INR\"}"))
          .jsonPath("$.errors[0].pointer")
          .isEqualTo("#/amountMinor");
    }
    rejected(transfer("{" + ids() + ",\"currency\":\"INR\"}"))
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/amountMinor");
    assertThat(snapshot()).isEqualTo(before);
  }

  /** NFR-SEC-2: the largest allowed amount, 10¹² minor units, is accepted. */
  @Test
  void acceptsTheLargestAllowedAmount() {
    UUID rich = wallet();
    deposit(rich, 1_000_000_000_000L);

    transfer(
            "{\"sourceWalletId\":\""
                + rich
                + "\",\"destinationWalletId\":\""
                + destination
                + "\",\"amountMinor\":1000000000000,\"currency\":\"INR\"}")
        .expectStatus()
        .isCreated();
    assertThat(balance(destination)).isEqualTo(1_000_000_000_000L);
  }

  /**
   * NFR-SEC-1: a malformed ID in any path is 400 VALIDATION_FAILED naming the parameter, and one in
   * a deposit or transfer body names the field. No count or balance changes.
   */
  @Test
  void rejectsMalformedIdsInEveryPathAndBody() {
    Snapshot before = snapshot();
    for (String bad : List.of("not-a-uuid", "123", "0000000-0000-0000-0000-00000000000g")) {
      rejected(http.get().uri("/api/v1/wallets/{id}", bad).exchange())
          .jsonPath("$.errors[0].parameter")
          .isEqualTo("walletId");
      rejected(http.get().uri("/api/v1/wallets/{id}/entries", bad).exchange())
          .jsonPath("$.errors[0].parameter")
          .isEqualTo("walletId");
      rejected(http.get().uri("/api/v1/transactions/{id}", bad).exchange())
          .jsonPath("$.errors[0].parameter")
          .isEqualTo("transactionId");
      rejected(json(http.post().uri("/api/v1/users/{id}/wallets", bad), "{\"currency\":\"INR\"}"))
          .jsonPath("$.errors[0].parameter")
          .isEqualTo("userId");
      rejected(reversal(bad, "{\"reason\":\"Malformed ID probe\"}"))
          .jsonPath("$.errors[0].parameter")
          .isEqualTo("transactionId");
    }
    for (String bad : List.of("\"not-a-uuid\"", "42")) {
      rejected(deposit("{\"walletId\":" + bad + ",\"amountMinor\":1,\"currency\":\"INR\"}"))
          .jsonPath("$.errors[0].pointer")
          .isEqualTo("#/walletId");
    }
    rejected(
            transfer(
                "{\"sourceWalletId\":\"not-a-uuid\",\"destinationWalletId\":\""
                    + destination
                    + "\",\"amountMinor\":1,\"currency\":\"INR\"}"))
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/sourceWalletId");
    rejected(
            transfer(
                "{\"sourceWalletId\":\""
                    + source
                    + "\",\"destinationWalletId\":42,\"amountMinor\":1,\"currency\":\"INR\"}"))
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/destinationWalletId");
    assertThat(snapshot()).isEqualTo(before);
  }

  /**
   * TQ-9, NFR-SEC-1: SQL-injection probes in paths, query parameters and body fields are answered
   * with 400 or 404, never run. No count or balance changes, and the ledger still reconciles.
   */
  @Test
  void sqlInjectionProbesChangeNothing() {
    Snapshot before = snapshot();
    for (String probe : SQL_INJECTION_PROBES) {
      rejectedOrNotFound(http.get().uri("/api/v1/wallets/{id}", probe).exchange());
      rejectedOrNotFound(http.get().uri("/api/v1/transactions/{id}", probe).exchange());
      rejectedOrNotFound(
          http.get()
              .uri(u ->
                  u.path("/api/v1/wallets/" + source + "/entries")
                      .queryParam("cursor", "{c}")
                      .build(probe))
              .exchange());
      rejectedOrNotFound(
          http.get()
              .uri(u ->
                  u.path("/api/v1/wallets/" + source + "/entries")
                      .queryParam("limit", "{l}")
                      .build(probe))
              .exchange());
      rejectedOrNotFound(reversal(probe, "{\"reason\":\"Injection probe\"}"));
      rejectedOrNotFound(
          deposit("{\"walletId\":" + quoted(probe) + ",\"amountMinor\":1,\"currency\":\"INR\"}"));
      rejectedOrNotFound(
          json(
              http.post().uri("/api/v1/users/{id}/wallets", source),
              "{\"currency\":" + quoted(probe) + "}"));
      rejectedOrNotFound(
          transfer(
              "{\"sourceWalletId\":"
                  + quoted(probe)
                  + ",\"destinationWalletId\":\""
                  + destination
                  + "\",\"amountMinor\":1,\"currency\":\"INR\"}"));
      rejectedOrNotFound(
          transfer("{" + ids() + ",\"amountMinor\":1,\"currency\":" + quoted(probe) + "}"));
    }
    assertThat(snapshot()).isEqualTo(before);
    http.get()
        .uri(ReconciliationController.PATH)
        .header(AdminTokenFilter.HEADER, TOKEN)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.status")
        .isEqualTo("BALANCED");
  }

  /** NFR-SEC-1: a JSON object that repeats a key is ambiguous, so it is rejected. */
  @Test
  void rejectsDuplicateJsonKeys() {
    Snapshot before = snapshot();
    rejected(
        transfer("{" + ids() + ",\"amountMinor\":1,\"amountMinor\":2000,\"currency\":\"INR\"}"));
    rejected(
        json(
            http.post().uri("/api/v1/users"),
            "{\"name\":\"Dup\",\"email\":\"a@x.test\",\"email\":\"b@x.test\"}"));
    assertThat(snapshot()).isEqualTo(before);
  }

  /** NFR-SEC-1: free-text fields are capped, so an oversized value is 400 on that field. */
  @Test
  void rejectsOverlongText() {
    Snapshot before = snapshot();
    rejected(
            deposit(
                "{\"walletId\":\""
                    + source
                    + "\",\"amountMinor\":1,\"currency\":\"INR\",\"description\":\""
                    + "d".repeat(256)
                    + "\"}"))
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/description");
    rejected(
            transfer(
                "{"
                    + ids()
                    + ",\"amountMinor\":1,\"currency\":\"INR\",\"description\":\""
                    + "d".repeat(256)
                    + "\"}"))
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/description");
    rejected(reversal(transaction.toString(), "{\"reason\":\"" + "r".repeat(256) + "\"}"))
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/reason");
    rejected(
            json(
                http.post().uri("/api/v1/users"),
                "{\"name\":\"Long\",\"email\":\"" + "e".repeat(250) + "@x.test\"}"))
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/email");
    assertThat(snapshot()).isEqualTo(before);
  }

  /**
   * NFR-SEC-4, BR-5: both admin routes, with any method, reject a missing, wrong or repeated token
   * with 401, even when the rest of the request is also invalid (the token is checked first).
   */
  @Test
  void everyAdminRouteNeedsTheToken() {
    Snapshot before = snapshot();
    String reversals = "/api/v1/transactions/" + transaction + "/reversals";
    for (String path : List.of(ReconciliationController.PATH, reversals)) {
      unauthorized(http.get().uri(path).exchange());
      unauthorized(http.post().uri(path).exchange());
      unauthorized(http.delete().uri(path).exchange());
      unauthorized(http.get().uri(path).header(AdminTokenFilter.HEADER, "wrong").exchange());
      unauthorized(http.get().uri(path).header(AdminTokenFilter.HEADER, TOKEN, TOKEN).exchange());
    }
    unauthorized(
        http.post()
            .uri("/api/v1/transactions/not-a-uuid/reversals")
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"amountMinor\":-1}")
            .exchange());
    assertThat(snapshot()).isEqualTo(before);
  }

  // --- requests ------------------------------------------------------------------------------

  private RestTestClient.ResponseSpec deposit(String body) {
    return json(
        http.post().uri("/api/v1/deposits").header("Idempotency-Key", UUID.randomUUID().toString()),
        body);
  }

  private RestTestClient.ResponseSpec transfer(String body) {
    return json(
        http.post()
            .uri("/api/v1/transfers")
            .header("Idempotency-Key", UUID.randomUUID().toString()),
        body);
  }

  private RestTestClient.ResponseSpec reversal(String transactionId, String body) {
    return json(
        http.post()
            .uri("/api/v1/transactions/{id}/reversals", transactionId)
            .header(AdminTokenFilter.HEADER, TOKEN)
            .header("Idempotency-Key", UUID.randomUUID().toString()),
        body);
  }

  private static RestTestClient.ResponseSpec json(
      RestTestClient.RequestBodySpec request, String body) {
    return request.contentType(MediaType.APPLICATION_JSON).body(body).exchange();
  }

  private String ids() {
    return "\"sourceWalletId\":\"" + source + "\",\"destinationWalletId\":\"" + destination + "\"";
  }

  private static String quoted(String text) {
    return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  // --- expectations --------------------------------------------------------------------------

  /** 400 VALIDATION_FAILED, as a problem (ADR-0010). */
  private static RestTestClient.BodyContentSpec rejected(RestTestClient.ResponseSpec response) {
    return response
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("VALIDATION_FAILED");
  }

  /** TQ-9: a probe may be malformed (400) or simply match nothing (404), never anything else. */
  private static void rejectedOrNotFound(RestTestClient.ResponseSpec response) {
    response
        .expectStatus()
        .value(status -> assertThat(status).as("probe status").isIn(400, 404))
        .expectBody()
        .jsonPath("$.code")
        .value(code -> assertThat(code).isNotEqualTo("INTERNAL_ERROR"));
  }

  private static void unauthorized(RestTestClient.ResponseSpec response) {
    response
        .expectStatus()
        .isUnauthorized()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("ADMIN_TOKEN_INVALID");
  }

  // --- data ----------------------------------------------------------------------------------

  /** Row counts, including idempotency records, and every wallet balance. */
  private record Snapshot(
      long users,
      long wallets,
      long transactions,
      long entries,
      long idempotencyRecords,
      List<Long> balances) {}

  private Snapshot snapshot() {
    return new Snapshot(
        count("users"),
        count("wallets"),
        count("ledger_transactions"),
        count("ledger_entries"),
        count("idempotency_keys"),
        jdbc.sql("SELECT balance_minor FROM wallets ORDER BY id").query(Long.class).list());
  }

  private long count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
  }

  private long balance(UUID wallet) {
    return jdbc.sql("SELECT balance_minor FROM wallets WHERE id = :id")
        .param("id", wallet)
        .query(Long.class)
        .single();
  }

  private UUID wallet() {
    UUID user =
        json(
                http.post().uri("/api/v1/users"),
                "{\"name\":\"Security IT\",\"email\":\"" + UUID.randomUUID() + "@example.test\"}")
            .expectStatus()
            .isCreated()
            .expectBody(UserResponse.class)
            .returnResult()
            .getResponseBody()
            .id();
    return json(http.post().uri("/api/v1/users/{id}/wallets", user), "{\"currency\":\"INR\"}")
        .expectStatus()
        .isCreated()
        .expectBody(WalletResponse.class)
        .returnResult()
        .getResponseBody()
        .id();
  }

  /** Funds {@code wallet} the way the deposit endpoint does, through the idempotency service. */
  private UUID deposit(UUID wallet, long amount) {
    String key = UUID.randomUUID().toString();
    retry.execute(() ->
        idempotency.execute(
            key,
            new byte[32],
            () -> renderer.renderTransaction(deposits.deposit(wallet, amount, "INR", null, key))));
    return jdbc.sql("SELECT id FROM ledger_transactions WHERE idempotency_key = :key")
        .param("key", key)
        .query(UUID.class)
        .single();
  }
}
