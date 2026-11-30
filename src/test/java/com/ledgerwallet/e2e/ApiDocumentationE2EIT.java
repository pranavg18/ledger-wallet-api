package com.ledgerwallet.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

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
  void generatedHealthDescribesTheDatabaseOutage() {
    docs()
        .jsonPath("$.paths['/actuator/health'].get.responses['503'].content['application/json']")
        .exists();
  }

  @Test
  void generatedReconciliationDescribesReportAndDiscrepancyConstraints() {
    docs()
        .jsonPath("$.components.schemas.ReconciliationResponse.required")
        .isArray()
        .jsonPath("$.components.schemas.Counts.properties.entries.minimum")
        .isEqualTo(0)
        .jsonPath("$.components.schemas.DiscrepancyBody.oneOf")
        .isArray();
  }

  @Test
  void generatedReconciliationDescribesTheProblemResponses() {
    var result = docs();
    String responses = "$.paths['/api/v1/admin/reconciliation'].get.responses";
    for (String status : new String[] {"401", "406", "500"}) {
      result
          .jsonPath(responses + "['" + status + "'].content['application/problem+json']")
          .exists();
    }
    result.jsonPath(responses + "['401'].headers['WWW-Authenticate']").exists();
  }

  @Test
  void capturesLiveUnauthorizedReconciliationProblem() throws IOException {
    byte[] body =
        http.get()
            .uri("/api/v1/admin/reconciliation")
            .exchange()
            .expectStatus()
            .isUnauthorized()
            .expectHeader()
            .exists(HttpHeaders.WWW_AUTHENTICATE)
            .expectHeader()
            .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
            .expectBody()
            .jsonPath("$.code")
            .isEqualTo("ADMIN_TOKEN_INVALID")
            .returnResult()
            .getResponseBodyContent();
    assertThat(body).isNotEmpty();
    Files.write(Path.of("target", "reconciliation-401.json"), body);
  }

  private RestTestClient.BodyContentSpec docs() {
    return http.get().uri("/v3/api-docs").exchange().expectStatus().isOk().expectBody();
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
