package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.service.IdempotencyService;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Which errors an idempotency record may store can't drift from the HTTP catalogue (FR-2.6,
 * ADR-0007 §3, ADR-0010 §2).
 *
 * <p>FR-2.6 stores a business rejection: a 404, 409 or 422. It never stores the two errors of the
 * idempotency protocol itself, which share those statuses. {@link IdempotencyService#isStored}
 * decides by code, and {@link ProblemType} decides the status. This test ties the two together, so
 * a new {@code ErrorCode}, or a status change in the catalogue, fails here until both agree.
 */
class StoredErrorCodeDriftTest {

  /** FR-2.6: the statuses a stored business rejection may have. */
  private static final Set<Integer> STORED_STATUSES = Set.of(404, 409, 422);

  /** FR-2.5, FR-2.4: protocol errors with a stored status that must still never be stored. */
  private static final Set<ErrorCode> PROTOCOL_ERRORS =
      EnumSet.of(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS, ErrorCode.IDEMPOTENCY_KEY_REUSED);

  /** FR-2.6: a code is stored exactly when it is a 404, 409 or 422 business rejection. */
  @Test
  void storesExactlyTheBusinessRejections() {
    for (ErrorCode code : ErrorCode.values()) {
      int status = ProblemType.of(code).status().value();
      boolean businessRejection =
          STORED_STATUSES.contains(status) && !PROTOCOL_ERRORS.contains(code);

      assertThat(IdempotencyService.isStored(code))
          .as("%s (HTTP %d) stored", code, status)
          .isEqualTo(businessRejection);
    }
  }

  /**
   * FR-2.4, FR-2.5: the exclusion above is real, because both protocol errors have a stored status.
   * If the catalogue moved them, this test, not a silent change, would say so.
   */
  @Test
  void protocolErrorsShareTheStoredStatuses() {
    for (ErrorCode code : PROTOCOL_ERRORS) {
      assertThat(STORED_STATUSES).contains(ProblemType.of(code).status().value());
    }
  }

  /** FR-2.6: 400s and 5xx are never stored, so a client can always retry them. */
  @Test
  void neverStoresAValidationFailureOrAServerError() {
    assertThat(
            Arrays.stream(ErrorCode.values())
                .filter(IdempotencyService::isStored)
                .map(code -> ProblemType.of(code).status().value()))
        .isNotEmpty()
        .allSatisfy(status -> assertThat(STORED_STATUSES).contains(status));
    assertThat(IdempotencyService.isStored(ErrorCode.VALIDATION_FAILED)).isFalse();
    assertThat(IdempotencyService.isStored(ErrorCode.CONCURRENCY_RETRY_EXHAUSTED)).isFalse();
  }
}
