package com.ledgerwallet.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Checks the published contract and the runtime description needed for drift checks (NFR-DOC-1).
 */
class ApiDocumentationE2EIT extends E2eTestBase {

  @Test
  void swaggerUiServesTheCheckedInContract() throws IOException {
    http.get().uri("/swagger-ui/index.html").exchange().expectStatus().isOk();
    http.get()
        .uri("/v3/api-docs/swagger-config")
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.url")
        .isEqualTo("/openapi.yaml");

    byte[] source = Files.readAllBytes(Path.of("docs", "openapi.yaml"));
    byte[] served =
        http.get()
            .uri("/openapi.yaml")
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody()
            .returnResult()
            .getResponseBodyContent();
    assertThat(served).isEqualTo(source);
  }

  @Test
  void generatedReconciliationDeclaresTheAdminTokenHeader() {
    http.get()
        .uri("/v3/api-docs")
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.paths['/api/v1/admin/reconciliation'].get.security[0].AdminToken")
        .isArray()
        .jsonPath("$.components.securitySchemes.AdminToken.type")
        .isEqualTo("apiKey")
        .jsonPath("$.components.securitySchemes.AdminToken.in")
        .isEqualTo("header")
        .jsonPath("$.components.securitySchemes.AdminToken.name")
        .isEqualTo("X-Admin-Token");
  }

  @Test
  void generatedOpenApiIncludesThePublicHealthEndpoint() throws IOException {
    byte[] document =
        http.get()
            .uri("/v3/api-docs")
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody()
            .jsonPath("$.openapi")
            .value(String.class, version -> assertThat(version).startsWith("3.1."))
            .jsonPath("$.paths['/actuator/health'].get")
            .exists()
            .returnResult()
            .getResponseBodyContent();
    assertThat(document).isNotEmpty();
    Files.write(Path.of("target", "generated-openapi.json"), document);
  }
}
