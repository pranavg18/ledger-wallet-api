package com.ledgerwallet.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.e2e.E2eTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spring MVC reads request bodies with the strict mapper (NFR-SEC-1, NFR-SEC-2, TQ-6, TQ-9).
 *
 * <p>Uses a test-only endpoint, because no API endpoint exists yet. The real endpoints get their
 * own negative tests in T3.13.
 */
class StrictJsonInputIT extends E2eTestBase {

  private static final String PATH = "/test-only/strict-json";

  @Autowired JsonMapper jsonMapper;

  /** NFR-SEC-1: the auto-configured mapper has the strict settings. */
  @Test
  void autoConfiguredMapperFailsOnUnknownProperties() {
    assertThat(jsonMapper.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)).isTrue();
    assertThat(jsonMapper.isEnabled(DeserializationFeature.ACCEPT_FLOAT_AS_INT)).isFalse();
  }

  /** NFR-SEC-2, TQ-6: a fractional amount is a 400, not a silently truncated amount. */
  @Test
  void rejectsAFractionalAmountWith400() {
    post("{\"amountMinor\":10.5,\"currency\":\"INR\"}").expectStatus().isBadRequest();
  }

  /** NFR-SEC-1: an unknown field is a 400. */
  @Test
  void rejectsAnUnknownFieldWith400() {
    post("{\"amountMinor\":5,\"currency\":\"INR\",\"reference\":\"x\"}")
        .expectStatus()
        .isBadRequest();
  }

  /** NFR-SEC-1: a quoted number is a 400. */
  @Test
  void rejectsAQuotedNumberWith400() {
    post("{\"amountMinor\":\"100\",\"currency\":\"INR\"}").expectStatus().isBadRequest();
  }

  /** A valid body still goes through unchanged. */
  @Test
  void acceptsAValidBody() {
    post("{\"amountMinor\":1000000000000,\"currency\":\"INR\"}")
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.amountMinor")
        .isEqualTo(1_000_000_000_000L);
  }

  private org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec post(
      String json) {
    return http.post().uri(PATH).contentType(MediaType.APPLICATION_JSON).body(json).exchange();
  }

  /** Registers the test-only endpoint for this test class only. */
  @TestConfiguration(proxyBeanMethods = false)
  static class EndpointConfiguration {

    @Bean
    EchoController strictJsonEchoController() {
      return new EchoController();
    }
  }

  /** Echoes the parsed body back, so the test can see what Jackson made of it. */
  @RestController
  static class EchoController {

    record Body(Long amountMinor, String currency, String description) {}

    @PostMapping(
        path = PATH,
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE)
    Body echo(@RequestBody Body body) {
      return body;
    }
  }
}
