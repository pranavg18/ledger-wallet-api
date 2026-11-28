package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.FieldViolation;
import com.ledgerwallet.e2e.E2eTestBase;
import jakarta.servlet.Filter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Every failure reaches the client as a catalogued RFC 9457 problem (NFR-USE-1, NFR-SEC-1,
 * NFR-SEC-5, ADR-0010).
 *
 * <p>Uses test-only endpoints, because no API endpoint exists yet. Each real endpoint asserts its
 * own codes in its E2E tests.
 */
class ProblemResponsesIT extends E2eTestBase {

  private static final String BASE = "/test-only/problems";

  /** NFR-USE-1, ADR-0010 §1: a domain rule gives its catalogued problem, without instance. */
  @Test
  void mapsADomainExceptionToItsProblem() {
    problem(http.get().uri(BASE + "/insufficient-funds").exchange(), 422)
        .jsonPath("$.type")
        .isEqualTo("/problems/insufficient-funds")
        .jsonPath("$.title")
        .isEqualTo("Insufficient funds")
        .jsonPath("$.status")
        .isEqualTo(422)
        .jsonPath("$.detail")
        .isEqualTo("The source wallet's balance is less than amountMinor.")
        .jsonPath("$.code")
        .isEqualTo("INSUFFICIENT_FUNDS")
        .jsonPath("$.instance")
        .doesNotExist()
        .jsonPath("$.errors")
        .doesNotExist();
  }

  /** ADR-0010 §3: service-level violations become sorted errors with JSON pointers. */
  @Test
  void listsServiceLevelViolationsSorted() {
    problem(http.get().uri(BASE + "/service-validation").exchange(), 400)
        .jsonPath("$.code")
        .isEqualTo("VALIDATION_FAILED")
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/amountMinor")
        .jsonPath("$.errors[1].pointer")
        .isEqualTo("#/currency")
        .jsonPath("$.errors[1].detail")
        .isEqualTo("must be a supported currency");
  }

  /** NFR-SEC-5: an unexpected failure is a 500 with no SQL, class name, message or stack trace. */
  @Test
  void hidesTheInternalsOfAnUnexpectedFailure() {
    String body =
        http.get()
            .uri(BASE + "/boom")
            .exchange()
            .expectStatus()
            .isEqualTo(500)
            .expectHeader()
            .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
            .expectBody(String.class)
            .returnResult()
            .getResponseBody();

    assertThat(body)
        .contains("\"code\":\"INTERNAL_ERROR\"")
        .contains(GlobalExceptionHandler.INTERNAL_DETAIL)
        .doesNotContain("SELECT")
        .doesNotContain("secret")
        .doesNotContain("com.ledgerwallet")
        .doesNotContain("Exception")
        .doesNotContain("\tat ");
  }

  /** ADR-0010 §2: a path nothing serves is 404 NOT_FOUND. */
  @Test
  void answersAnUnknownPathWithNotFound() {
    problem(http.get().uri("/test-only/no-such-path").exchange(), 404)
        .jsonPath("$.code")
        .isEqualTo("NOT_FOUND");
  }

  /** ADR-0010 §2: a wrong method is 405 METHOD_NOT_ALLOWED and keeps the Allow header. */
  @Test
  void answersAWrongMethodWithMethodNotAllowed() {
    RestTestClient.ResponseSpec response =
        http.delete().uri(BASE + "/insufficient-funds").exchange();

    response.expectHeader().exists(HttpHeaders.ALLOW);
    problem(response, 405).jsonPath("$.code").isEqualTo("METHOD_NOT_ALLOWED");
  }

  /** ADR-0010 §2: a body that isn't JSON is 415 UNSUPPORTED_MEDIA_TYPE. */
  @Test
  void answersAWrongContentTypeWithUnsupportedMediaType() {
    problem(
            http.post()
                .uri(BASE + "/body")
                .contentType(MediaType.TEXT_PLAIN)
                .body("amountMinor=5")
                .exchange(),
            415)
        .jsonPath("$.code")
        .isEqualTo("UNSUPPORTED_MEDIA_TYPE");
  }

  /** ADR-0010 §2: an Accept the endpoint can't satisfy is 406, still sent as problem+json. */
  @Test
  void answersAnUnacceptableAcceptWithNotAcceptable() {
    problem(http.get().uri(BASE + "/json").accept(MediaType.TEXT_HTML).exchange(), 406)
        .jsonPath("$.code")
        .isEqualTo("NOT_ACCEPTABLE");
  }

  /** NFR-SEC-1: malformed JSON is 400 VALIDATION_FAILED with no field. */
  @Test
  void answersMalformedJsonWithValidationFailed() {
    problem(post("{\"amountMinor\": 5,"), 400)
        .jsonPath("$.code")
        .isEqualTo("VALIDATION_FAILED")
        .jsonPath("$.detail")
        .isEqualTo(GlobalExceptionHandler.NOT_JSON_DETAIL)
        .jsonPath("$.errors")
        .isArray()
        .jsonPath("$.errors")
        .isEmpty();
  }

  /** RFC 6901: an unknown field literally named "a.b" keeps one pointer segment. */
  @Test
  void keepsALiteralDottedFieldNameAsOneSegment() {
    problem(post("{\"amountMinor\":5,\"currency\":\"INR\",\"a.b\":1}"), 400)
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/a.b")
        .jsonPath("$.errors[0].detail")
        .isEqualTo("unknown field");
  }

  /** NFR-SEC-1, NFR-SEC-5: an unknown field is named by pointer, never by Jackson's message. */
  @Test
  void namesAnUnknownFieldWithoutLeakingClassNames() {
    String body =
        problem(post("{\"amountMinor\":5,\"currency\":\"INR\",\"extra\":1}"), 400)
                    .jsonPath("$.errors[0].pointer")
                    .isEqualTo("#/extra")
                    .jsonPath("$.errors[0].detail")
                    .isEqualTo("unknown field")
                    .returnResult()
                    .getResponseBodyContent()
                instanceof byte[] bytes
            ? new String(bytes, java.nio.charset.StandardCharsets.UTF_8)
            : "";

    assertThat(body).isNotEmpty().doesNotContain("com.ledgerwallet").doesNotContain("Unrecognized");
  }

  /** NFR-SEC-2: a fractional amount names the field (the strict mapper rejects it). */
  @Test
  void namesAFractionalAmount() {
    problem(post("{\"amountMinor\":10.5,\"currency\":\"INR\"}"), 400)
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/amountMinor");
  }

  /** ADR-0010 §3: Bean Validation messages are English even when the client asks for German. */
  @Test
  void reportsBeanValidationErrorsInEnglish() {
    problem(
            http.post()
                .uri(BASE + "/body")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.ACCEPT_LANGUAGE, "de-DE")
                .body("{\"currency\":\"INRX\"}")
                .exchange(),
            400)
        .jsonPath("$.errors[0].pointer")
        .isEqualTo("#/amountMinor")
        .jsonPath("$.errors[0].detail")
        .isEqualTo("must not be null")
        .jsonPath("$.errors[1].pointer")
        .isEqualTo("#/currency");
  }

  /** NFR-SEC-1: a malformed UUID in the path names the parameter. */
  @Test
  void namesAMalformedPathId() {
    problem(http.get().uri(BASE + "/wallets/not-a-uuid").exchange(), 400)
        .jsonPath("$.errors[0].parameter")
        .isEqualTo("walletId");
  }

  /** ADR-0010 §6: an exception thrown in a filter reaches /error and still becomes a problem. */
  @Test
  void turnsAFilterFailureIntoAProblem() {
    String body =
        http.get()
            .uri("/test-only/filter-boom")
            .exchange()
            .expectStatus()
            .isEqualTo(500)
            .expectBody(String.class)
            .returnResult()
            .getResponseBody();

    assertThat(body).contains("\"code\":\"INTERNAL_ERROR\"").doesNotContain("filter secret");
  }

  private RestTestClient.ResponseSpec post(String json) {
    return http.post()
        .uri(BASE + "/body")
        .contentType(MediaType.APPLICATION_JSON)
        .body(json)
        .exchange();
  }

  private static RestTestClient.BodyContentSpec problem(
      RestTestClient.ResponseSpec response, int status) {
    return response
        .expectStatus()
        .isEqualTo(status)
        .expectHeader()
        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody();
  }

  /** Registers the test-only endpoints and filter for this class only. */
  @TestConfiguration(proxyBeanMethods = false)
  static class TestEndpoints {

    @Bean
    ProblemProbeController problemProbeController() {
      return new ProblemProbeController();
    }

    @Bean
    FilterRegistrationBean<Filter> failingFilter() {
      FilterRegistrationBean<Filter> registration =
          new FilterRegistrationBean<>((request, response, chain) -> {
            throw new IllegalStateException("filter secret SELECT * FROM ledger_entries");
          });
      registration.addUrlPatterns("/test-only/filter-boom");
      return registration;
    }
  }

  /** Throws each kind of failure on request. */
  @RestController
  static class ProblemProbeController {

    record Body(@NotNull Long amountMinor, @Size(max = 3) String currency) {}

    @GetMapping(path = BASE + "/insufficient-funds", produces = MediaType.APPLICATION_JSON_VALUE)
    String insufficientFunds() {
      throw new DomainException(
          ErrorCode.INSUFFICIENT_FUNDS, "The source wallet's balance is less than amountMinor.");
    }

    @GetMapping(path = BASE + "/service-validation", produces = MediaType.APPLICATION_JSON_VALUE)
    String serviceValidation() {
      throw new DomainException(
          ErrorCode.VALIDATION_FAILED,
          "The request has 2 invalid inputs.",
          List.of(
              new FieldViolation("currency", "must be a supported currency"),
              new FieldViolation("amountMinor", "must be at most 1000000000000")));
    }

    @GetMapping(path = BASE + "/boom", produces = MediaType.APPLICATION_JSON_VALUE)
    String boom() {
      throw new IllegalStateException(
          "secret SELECT balance_minor FROM wallets WHERE id = 1 at com.ledgerwallet.Secret");
    }

    @GetMapping(path = BASE + "/json", produces = MediaType.APPLICATION_JSON_VALUE)
    Body json() {
      return new Body(1L, "INR");
    }

    @PostMapping(
        path = BASE + "/body",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE)
    Body body(@Valid @RequestBody Body body) {
      return body;
    }

    @GetMapping(path = BASE + "/wallets/{walletId}", produces = MediaType.APPLICATION_JSON_VALUE)
    String wallet(@PathVariable UUID walletId) {
      return walletId.toString();
    }
  }
}
