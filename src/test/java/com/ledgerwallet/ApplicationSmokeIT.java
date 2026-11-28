package com.ledgerwallet;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.e2e.E2eTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Boots the whole application against an isolated PostgreSQL container and checks that the database
 * and the read-only health endpoint (used by the local-check skill) are working.
 */
class ApplicationSmokeIT extends E2eTestBase {

  @Autowired JdbcClient jdbc;

  @Test
  void connectsToPostgres() {
    String version = jdbc.sql("select version()").query(String.class).single();

    assertThat(version).startsWith("PostgreSQL");
  }

  @Test
  void healthEndpointReportsUp() {
    http.get()
        .uri("/actuator/health")
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.status")
        .isEqualTo("UP");
  }
}
