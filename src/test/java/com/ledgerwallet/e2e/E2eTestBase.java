package com.ledgerwallet.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.ledgerwallet.TestcontainersConfiguration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Runs the application on a random HTTP port with disposable PostgreSQL for system tests (SE-6,
 * TQ-3, TQ-5, NFR-DB-3).
 */
@Tag("e2e")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
public abstract class E2eTestBase {

  private static final String CURRENCY = "INR";

  @LocalServerPort private int port;

  /** HTTP client for requests and assertions against the running application (TQ-3). */
  protected RestTestClient http;

  @BeforeEach
  final void setUpHttpClient() {
    http = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
  }

  /**
   * Creates a fresh user and INR wallet and funds it through a deposit (FR-1.1, FR-1.2, FR-1.6,
   * FR-2.2). Use after the user, wallet and deposit endpoints land.
   *
   * @param amountMinor positive deposit amount in minor units
   * @return ID of the funded wallet
   */
  protected final UUID fundedWallet(long amountMinor) {
    UUID userId =
        createdId(
            http.post()
                .uri("/api/v1/users")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Test user", "email", UUID.randomUUID() + "@example.test"))
                .exchange());
    UUID walletId =
        createdId(
            http.post()
                .uri("/api/v1/users/{userId}/wallets", userId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("currency", CURRENCY))
                .exchange());
    http.post()
        .uri("/api/v1/deposits")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("walletId", walletId, "amountMinor", amountMinor, "currency", CURRENCY))
        .exchange()
        .expectStatus()
        .isCreated();
    return walletId;
  }

  private static UUID createdId(RestTestClient.ResponseSpec response) {
    CreatedResource body =
        response
            .expectStatus()
            .isCreated()
            .expectBody(CreatedResource.class)
            .returnResult()
            .getResponseBody();
    assertThat(body).isNotNull();
    assertThat(body.id()).isNotNull();
    return body.id();
  }

  @JsonIgnoreProperties(ignoreUnknown = true)
  private record CreatedResource(UUID id) {}
}
