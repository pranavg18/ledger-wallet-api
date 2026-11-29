package com.ledgerwallet.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.repository.WalletRepository;
import java.util.Currency;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/** FR-1.1 to FR-1.5 and FR-1.7 over real HTTP, with the error catalogue of ADR-0010 (TQ-3). */
class UsersAndWalletsE2eIT extends E2eTestBase {

  @Autowired WalletRepository wallets;

  /** FR-1.1: 201 with the trimmed email; the same address in another case is 409. */
  @Test
  void createsAUserAndRejectsTheSameEmailInAnotherCase() {
    String email = UUID.randomUUID() + "@Example.test";

    postUser("Asha", "  " + email + " ")
        .expectStatus()
        .isCreated()
        .expectBody()
        .jsonPath("$.id")
        .exists()
        .jsonPath("$.name")
        .isEqualTo("Asha")
        .jsonPath("$.email")
        .isEqualTo(email)
        .jsonPath("$.createdAt")
        .exists();
    postUser("Other", email.toLowerCase())
        .expectStatus()
        .isEqualTo(409)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("EMAIL_ALREADY_EXISTS");
  }

  /** FR-1.1, NFR-USE-1: an invalid email or name is 400 VALIDATION_FAILED on that field. */
  @Test
  void rejectsInvalidUserInput() {
    for (String email : new String[] {"no-at-sign", "a@@x.test", "a b@x.test", "@x.test", ""}) {
      postUser("Asha", email)
          .expectStatus()
          .isBadRequest()
          .expectBody()
          .jsonPath("$.code")
          .isEqualTo("VALIDATION_FAILED")
          .jsonPath("$.errors[0].pointer")
          .isEqualTo("#/email");
    }
    postUser("x".repeat(101), UUID.randomUUID() + "@x.test")
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/name");
  }

  /** FR-1.2 to FR-1.4: a new wallet is 201 with balance 0 and reads back the same. */
  @Test
  void createsAndReadsAWallet() {
    UUID user = createUser();
    String body = postWalletBody(user, "USD");
    String walletId = idOf(body);

    assertThat(body).contains("\"balanceMinor\":0", "\"currency\":\"USD\"");
    http.get()
        .uri("/api/v1/wallets/{id}", walletId)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.id")
        .isEqualTo(walletId)
        .jsonPath("$.userId")
        .isEqualTo(user.toString())
        .jsonPath("$.currency")
        .isEqualTo("USD")
        .jsonPath("$.balanceMinor")
        .isEqualTo(0)
        .jsonPath("$.createdAt")
        .exists();
  }

  /** FR-1.2: duplicate 409, unknown user 404, unsupported or malformed currency 400. */
  @Test
  void rejectsBadWalletRequests() {
    UUID user = createUser();
    postWallet(user, "INR").expectStatus().isCreated();

    postWallet(user, "INR")
        .expectStatus()
        .isEqualTo(409)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("WALLET_ALREADY_EXISTS");
    postWallet(UUID.randomUUID(), "INR")
        .expectStatus()
        .isNotFound()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("USER_NOT_FOUND");
    for (String currency : new String[] {"GBP", "inr", "RUPEE"}) {
      postWallet(user, currency)
          .expectStatus()
          .isBadRequest()
          .expectBody()
          .jsonPath("$.code")
          .isEqualTo("VALIDATION_FAILED")
          .jsonPath("$.errors[0].pointer")
          .isEqualTo("#/currency");
    }
  }

  /** FR-1.7: system accounts and unknown IDs are 404 WALLET_NOT_FOUND; bad UUIDs are 400. */
  @Test
  void hidesSystemAccounts() {
    UUID system = wallets.findSystemAccount(Currency.getInstance("INR")).orElseThrow().id();

    for (UUID id : new UUID[] {system, UUID.randomUUID()}) {
      http.get()
          .uri("/api/v1/wallets/{id}", id)
          .exchange()
          .expectStatus()
          .isNotFound()
          .expectBody()
          .jsonPath("$.code")
          .isEqualTo("WALLET_NOT_FOUND");
      http.get().uri("/api/v1/wallets/{id}/entries", id).exchange().expectStatus().isNotFound();
    }
    http.get().uri("/api/v1/wallets/not-a-uuid").exchange().expectStatus().isBadRequest();
  }

  /** FR-1.5: a new wallet's statement is empty with no cursor; limit and cursor are validated. */
  @Test
  void validatesStatementParameters() {
    String wallet = idOf(postWalletBody(createUser(), "INR"));

    http.get()
        .uri("/api/v1/wallets/{id}/entries", wallet)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.items")
        .isEmpty()
        .jsonPath("$.nextCursor")
        .isEmpty();
    for (String query :
        new String[] {"limit=0", "limit=201", "limit=abc", "cursor=!!", "cursor=MA"}) {
      http.get()
          .uri("/api/v1/wallets/" + wallet + "/entries?" + query)
          .exchange()
          .expectStatus()
          .isBadRequest()
          .expectBody()
          .jsonPath("$.code")
          .isEqualTo("VALIDATION_FAILED")
          .jsonPath("$.errors[0].parameter")
          .isEqualTo(query.substring(0, query.indexOf('=')));
    }
  }

  private RestTestClient.ResponseSpec postUser(String name, String email) {
    return http.post()
        .uri("/api/v1/users")
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("name", name, "email", email))
        .exchange();
  }

  private RestTestClient.ResponseSpec postWallet(UUID user, String currency) {
    return http.post()
        .uri("/api/v1/users/{userId}/wallets", user)
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("currency", currency))
        .exchange();
  }

  private String postWalletBody(UUID user, String currency) {
    return new String(
        postWallet(user, currency)
            .expectStatus()
            .isCreated()
            .expectBody()
            .returnResult()
            .getResponseBodyContent());
  }

  private UUID createUser() {
    String body =
        new String(
            postUser("Test", UUID.randomUUID() + "@example.test")
                .expectStatus()
                .isCreated()
                .expectBody()
                .returnResult()
                .getResponseBodyContent());
    return UUID.fromString(idOf(body));
  }

  private static String idOf(String json) {
    String id = json.replaceAll("(?s).*\"id\"\\s*:\\s*\"([0-9a-f-]{36})\".*", "$1");
    assertThat(id).hasSize(36);
    return id;
  }
}
