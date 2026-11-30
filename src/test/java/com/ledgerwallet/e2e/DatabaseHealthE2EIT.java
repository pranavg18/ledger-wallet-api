package com.ledgerwallet.e2e;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Verifies that a real database outage is reflected in HTTP health (NFR-OBS-1, TQ-5). */
@DirtiesContext
@TestPropertySource(
    properties = {
      "spring.datasource.hikari.connection-timeout=1000",
      "spring.datasource.hikari.validation-timeout=500"
    })
class DatabaseHealthE2EIT extends E2eTestBase {

  @Autowired PostgreSQLContainer postgres;

  @Test
  void healthReportsDownWhenPostgresStops() {
    List<MediaType> formats =
        List.of(
            MediaType.APPLICATION_JSON,
            MediaType.parseMediaType("application/vnd.spring-boot.actuator.v2+json"),
            MediaType.parseMediaType("application/vnd.spring-boot.actuator.v3+json"));
    formats.forEach(format -> assertHealth(format, 200, "UP"));

    postgres.stop();

    formats.forEach(format -> assertHealth(format, 503, "DOWN"));
  }

  private void assertHealth(MediaType format, int status, String outcome) {
    http.get()
        .uri("/actuator/health")
        .accept(format)
        .exchange()
        .expectStatus()
        .isEqualTo(status)
        .expectHeader()
        .contentTypeCompatibleWith(format)
        .expectBody()
        .jsonPath("$.status")
        .isEqualTo(outcome);
  }
}
