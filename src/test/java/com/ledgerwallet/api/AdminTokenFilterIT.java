package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.e2e.E2eTestBase;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin paths need the exact token, checked before anything else (NFR-SEC-4, BR-5, FR-4.2, TQ-9,
 * ADR-0011).
 *
 * <p>Uses test-only handlers on the real admin paths, so the filter is tested on its own. The
 * reconciliation endpoint has its own token tests in {@link ReconciliationEndpointIT}, and the
 * reversal endpoint (T3.9) gets them when it lands.
 */
@TestPropertySource(properties = "ledger.admin-token=" + AdminTokenFilterIT.TOKEN)
class AdminTokenFilterIT extends E2eTestBase {

  static final String TOKEN = "it-admin-token-not-a-secret";
  private static final String ADMIN = "/api/v1/admin/test-only-probe";
  private static final String REVERSAL = "/api/v1/transactions/{id}/reversals";

  /** NFR-SEC-4: the right token passes. */
  @Test
  void letsTheRightTokenThrough() {
    http.get().uri(ADMIN).header(AdminTokenFilter.HEADER, TOKEN).exchange().expectStatus().isOk();
  }

  /** NFR-SEC-4: a missing token is 401 ADMIN_TOKEN_INVALID with a challenge. */
  @Test
  void rejectsAMissingToken() {
    rejected(http.get().uri(ADMIN).exchange());
  }

  /** NFR-SEC-4: a wrong token is 401, including one that only differs in its last character. */
  @Test
  void rejectsAWrongToken() {
    rejected(http.get().uri(ADMIN).header(AdminTokenFilter.HEADER, "wrong").exchange());
    rejected(
        http.get()
            .uri(ADMIN)
            .header(AdminTokenFilter.HEADER, TOKEN.substring(0, TOKEN.length() - 1) + "X")
            .exchange());
    rejected(http.get().uri(ADMIN).header(AdminTokenFilter.HEADER, "").exchange());
  }

  /** ADR-0011 §3: two token headers are rejected, even if both are right. */
  @Test
  void rejectsARepeatedHeader() {
    rejected(http.get().uri(ADMIN).header(AdminTokenFilter.HEADER, TOKEN, TOKEN).exchange());
  }

  /** ADR-0011 §1, OWASP API5: a wrong method without a token is 401, not 405. */
  @Test
  void rejectsAnyMethodOnAnAdminPathWithoutTheToken() {
    rejected(http.delete().uri(ADMIN).exchange());
    rejected(http.post().uri(ADMIN + "/").exchange());
  }

  /** FR-4.2: a reversal with a bad token and no Idempotency-Key is 401, not 400. */
  @Test
  void checksTheTokenBeforeTheIdempotencyKeyAndBody() {
    rejected(
        http.post()
            .uri(REVERSAL, UUID.randomUUID())
            .contentType(MediaType.APPLICATION_JSON)
            .body("{ this is not json")
            .exchange());
  }

  /** FR-4.2: with the token, the reversal path reaches the handler, which needs the key. */
  @Test
  void letsAnAuthorisedReversalReachItsHandler() {
    http.post()
        .uri(REVERSAL, UUID.randomUUID())
        .header(AdminTokenFilter.HEADER, TOKEN)
        .header("Idempotency-Key", "k-1")
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("reason", "test"))
        .exchange()
        .expectStatus()
        .isOk();
  }

  @LocalServerPort int serverPort;

  /**
   * ADR-0011 §1, OWASP API5: a path parameter, an encoded letter, a dot segment or a trailing slash
   * never reaches an admin handler without the token. The raw URIs are sent unmodified.
   */
  @ParameterizedTest
  @ValueSource(
      strings = {
        ADMIN + ";x=1",
        "/api/v1/%61dmin/test-only-probe",
        "/api/v1/wallets/../admin/test-only-probe",
        ADMIN + "/"
      })
  void neverReachesAnAdminHandlerWithoutTheToken(String rawPath) {
    EntityExchangeResult<byte[]> result =
        http.get()
            .uri(URI.create("http://localhost:" + serverPort + rawPath))
            .exchange()
            .expectBody()
            .returnResult();
    byte[] body = result.getResponseBodyContent();

    assertThat(result.getStatus().is2xxSuccessful()).as(rawPath).isFalse();
    assertThat(body == null ? "" : new String(body, StandardCharsets.UTF_8))
        .as(rawPath)
        .doesNotContain("\"ok\"");
  }

  /** SRS 2.3: client paths need no token. */
  @Test
  void leavesClientPathsOpen() {
    http.get().uri("/actuator/health").exchange().expectStatus().isOk();
  }

  static void rejected(RestTestClient.ResponseSpec response) {
    response
        .expectStatus()
        .isUnauthorized()
        .expectHeader()
        .valueEquals(HttpHeaders.WWW_AUTHENTICATE, AdminTokenFilter.CHALLENGE)
        .expectHeader()
        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("ADMIN_TOKEN_INVALID")
        .jsonPath("$.detail")
        .isEqualTo(AdminTokenFilter.DETAIL)
        .jsonPath("$.errors")
        .doesNotExist();
  }

  /** Registers test-only handlers on the admin paths for the token tests. */
  @TestConfiguration(proxyBeanMethods = false)
  static class TestEndpoints {

    @Bean
    AdminProbeController adminProbeController() {
      return new AdminProbeController();
    }
  }

  /** Stand-ins for the admin endpoints of T3.9 and T3.10. */
  @RestController
  static class AdminProbeController {

    @GetMapping(path = ADMIN, produces = MediaType.APPLICATION_JSON_VALUE)
    Map<String, Boolean> probe() {
      return Map.of("ok", true);
    }

    @PostMapping(
        path = REVERSAL,
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE)
    Map<String, Boolean> reverse(
        @PathVariable UUID id,
        @RequestHeader("Idempotency-Key") String key,
        @RequestBody Map<String, Object> body) {
      return Map.of("ok", true);
    }
  }
}
