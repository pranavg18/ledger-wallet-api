package com.ledgerwallet.e2e;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
    http.get().uri("/actuator/health").exchange().expectStatus().isOk();

    postgres.stop();

    http.get()
        .uri("/actuator/health")
        .exchange()
        .expectStatus()
        .isEqualTo(503)
        .expectBody()
        .jsonPath("$.status")
        .isEqualTo("DOWN");
  }
}
