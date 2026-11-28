package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.api.ProblemResponseWriter.ErrorItem;
import com.ledgerwallet.api.ProblemResponseWriter.Problem;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;

/** Problems have the exact ADR-0010 §1 shape (NFR-USE-1). */
class ProblemResponseWriterTest {

  private final ProblemResponseWriter writer =
      new ProblemResponseWriter(JsonMapper.builder().build());

  /** ADR-0010 §1: members in RFC order, no instance, no errors unless there are some. */
  @Test
  void writesTheAdr0010ShapeWithoutInstanceOrEmptyErrors() {
    Problem problem =
        Problem.of(
            ProblemType.INSUFFICIENT_FUNDS, "The source wallet's balance is too low.", List.of());

    assertThat(new String(writer.toBytes(problem), StandardCharsets.UTF_8))
        .isEqualTo(
            "{\"type\":\"/problems/insufficient-funds\",\"title\":\"Insufficient funds\","
                + "\"status\":422,\"detail\":\"The source wallet's balance is too low.\","
                + "\"code\":\"INSUFFICIENT_FUNDS\"}");
  }

  /** ADR-0010 §3: errors are sorted by locator and each has exactly one locator. */
  @Test
  void sortsErrorsAndUsesOneLocatorEach() {
    Problem problem =
        Problem.of(
            ProblemType.VALIDATION_FAILED,
            "The request has 3 invalid inputs.",
            List.of(
                ErrorItem.pointer("currency", "must be 3 letters"),
                ErrorItem.parameter("cursor", "has an invalid value"),
                ErrorItem.pointer("amountMinor", "must not be null")));

    String json = new String(writer.toBytes(problem), StandardCharsets.UTF_8);

    assertThat(json)
        .endsWith(
            "\"errors\":[{\"pointer\":\"#/amountMinor\",\"detail\":\"must not be null\"},"
                + "{\"pointer\":\"#/currency\",\"detail\":\"must be 3 letters\"},"
                + "{\"parameter\":\"cursor\",\"detail\":\"has an invalid value\"}]}");
  }

  /** RFC 6901: Spring paths split on dots and indexes, exact segments never do; ~ and / escaped. */
  @Test
  void convertsFieldPathsToJsonPointers() {
    assertThat(ErrorItem.pointer("items[0].name", "x").pointer()).isEqualTo("#/items/0/name");
    assertThat(ErrorItem.pointerToSegments(List.of("a.b"), "x").pointer()).isEqualTo("#/a.b");
    assertThat(ErrorItem.pointerToSegments(List.of("a~b/c"), "x").pointer()).isEqualTo("#/a~0b~1c");
    assertThat(ErrorItem.pointer("", "x").pointer()).isEqualTo("#");
  }

  /** OpenAPI Problem schema: VALIDATION_FAILED always has an errors array, even an empty one. */
  @Test
  void alwaysIncludesErrorsForValidationFailed() {
    Problem problem = Problem.of(ProblemType.VALIDATION_FAILED, "Not JSON.", List.of());

    assertThat(new String(writer.toBytes(problem), StandardCharsets.UTF_8))
        .endsWith("\"code\":\"VALIDATION_FAILED\",\"errors\":[]}");
  }

  /** OpenAPI Problem schema: no other code may carry errors. */
  @Test
  void rejectsErrorsOnOtherCodes() {
    List<ErrorItem> errors = List.of(ErrorItem.parameter("cursor", "x"));

    assertThatThrownBy(() -> Problem.of(ProblemType.NOT_FOUND, "No.", errors))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** RFC 9457 §3.1.2: the HTTP status equals the problem's status, and the type is problem+json. */
  @Test
  void buildsAResponseWithMatchingStatusAndProblemJson() {
    HttpHeaders extra = new HttpHeaders();
    extra.add(HttpHeaders.ALLOW, "GET");

    ResponseEntity<Object> response =
        writer.entity(Problem.of(ProblemType.METHOD_NOT_ALLOWED, "No.", List.of()), extra);

    assertThat(response.getStatusCode().value()).isEqualTo(405);
    assertThat(response.getHeaders().getContentType())
        .isEqualTo(ProblemResponseWriter.PROBLEM_JSON);
    assertThat(response.getHeaders().getFirst(HttpHeaders.ALLOW)).isEqualTo("GET");
  }
}
