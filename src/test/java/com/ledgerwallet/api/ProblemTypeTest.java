package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.domain.ErrorCode;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The error catalogue matches ADR-0010 §2 (NFR-USE-1, NFR-MNT-1). */
class ProblemTypeTest {

  private static final Set<String> API_ONLY =
      Set.of(
          "IDEMPOTENCY_KEY_MISSING",
          "IDEMPOTENCY_KEY_INVALID",
          "ADMIN_TOKEN_INVALID",
          "NOT_FOUND",
          "METHOD_NOT_ALLOWED",
          "NOT_ACCEPTABLE",
          "UNSUPPORTED_MEDIA_TYPE",
          "INTERNAL_ERROR");

  /** NFR-USE-1: 22 published codes, 14 service-facing plus 8 raised only in the api layer. */
  @Test
  void catalogueHasTheTwentyTwoCodesOfAdr0010() {
    assertThat(ProblemType.values()).hasSize(22);
    assertThat(ErrorCode.values()).hasSize(14);
    Set<String> problemCodes =
        Arrays.stream(ProblemType.values()).map(ProblemType::code).collect(Collectors.toSet());
    Set<String> domainCodes =
        Arrays.stream(ErrorCode.values()).map(Enum::name).collect(Collectors.toSet());
    assertThat(problemCodes).containsAll(domainCodes).containsAll(API_ONLY);
    assertThat(domainCodes).doesNotContainAnyElementsOf(API_ONLY);
  }

  /** NFR-USE-1: every service-facing code maps to the problem with the same published code. */
  @Test
  void mapsEveryErrorCodeToTheSameNamedProblem() {
    for (ErrorCode code : ErrorCode.values()) {
      assertThat(ProblemType.of(code).code()).isEqualTo(code.name());
    }
  }

  /** NFR-USE-1: statuses as in the ADR-0010 §2 table. */
  @Test
  void usesTheStatusesOfTheCatalogue() {
    Map<String, Integer> expected =
        Map.ofEntries(
            Map.entry("VALIDATION_FAILED", 400),
            Map.entry("IDEMPOTENCY_KEY_MISSING", 400),
            Map.entry("IDEMPOTENCY_KEY_INVALID", 400),
            Map.entry("ADMIN_TOKEN_INVALID", 401),
            Map.entry("USER_NOT_FOUND", 404),
            Map.entry("WALLET_NOT_FOUND", 404),
            Map.entry("TRANSACTION_NOT_FOUND", 404),
            Map.entry("NOT_FOUND", 404),
            Map.entry("METHOD_NOT_ALLOWED", 405),
            Map.entry("NOT_ACCEPTABLE", 406),
            Map.entry("UNSUPPORTED_MEDIA_TYPE", 415),
            Map.entry("EMAIL_ALREADY_EXISTS", 409),
            Map.entry("WALLET_ALREADY_EXISTS", 409),
            Map.entry("ALREADY_REVERSED", 409),
            Map.entry("IDEMPOTENCY_REQUEST_IN_PROGRESS", 409),
            Map.entry("SAME_WALLET", 422),
            Map.entry("CURRENCY_MISMATCH", 422),
            Map.entry("INSUFFICIENT_FUNDS", 422),
            Map.entry("CANNOT_REVERSE_REVERSAL", 422),
            Map.entry("IDEMPOTENCY_KEY_REUSED", 422),
            Map.entry("INTERNAL_ERROR", 500),
            Map.entry("CONCURRENCY_RETRY_EXHAUSTED", 503));
    for (ProblemType type : ProblemType.values()) {
      assertThat(type.status().value()).as(type.code()).isEqualTo(expected.get(type.code()));
    }
  }

  /** ADR-0010 §1: one full-path type URI per code, and a distinct non-blank title. */
  @Test
  void derivesFullPathTypesAndDistinctTitles() {
    assertThat(ProblemType.INSUFFICIENT_FUNDS.type()).isEqualTo("/problems/insufficient-funds");
    assertThat(ProblemType.IDEMPOTENCY_KEY_REUSED.type())
        .isEqualTo("/problems/idempotency-key-reused");
    for (ProblemType type : ProblemType.values()) {
      assertThat(type.type()).matches("/problems/[a-z]+(-[a-z]+)*");
      assertThat(type.title()).isNotBlank();
    }
    assertThat(Arrays.stream(ProblemType.values()).map(ProblemType::title).distinct())
        .hasSize(ProblemType.values().length);
  }
}
