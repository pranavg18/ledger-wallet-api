package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.api.ProblemResponseWriter.Problem;
import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.FieldViolation;
import com.ledgerwallet.e2e.E2eTestBase;
import com.ledgerwallet.service.IdempotencyService.Response;
import com.ledgerwallet.service.StoredResponseRenderer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The idempotency boundary stores the same RFC 9457 bytes the API serves (FR-2.6, TQ-8). */
class ApiStoredResponseRendererIT extends E2eTestBase {

  @Autowired StoredResponseRenderer renderer;
  @Autowired ProblemResponseWriter problemWriter;

  /** FR-2.6, TQ-8: a stored business rejection matches the API problem writer exactly. */
  @Test
  void rendersStoredBusinessRejectionsUsingTheApiProblemWriter() {
    DomainException exception =
        new DomainException(
            ErrorCode.INSUFFICIENT_FUNDS, "The source wallet's balance is too low.");

    Response response = renderer.render(exception);

    String expected =
        new String(
            problemWriter.toBytes(
                Problem.of(ProblemType.INSUFFICIENT_FUNDS, exception.detail(), List.of())),
            StandardCharsets.UTF_8);
    assertThat(response.status()).isEqualTo(422);
    assertThat(response.contentType()).isEqualTo(ProblemResponseWriter.PROBLEM_JSON.toString());
    assertThat(response.body()).isEqualTo(expected);
  }

  /** FR-2.6, TQ-8: validation errors retain their sorted RFC 9457 field-pointer list. */
  @Test
  void rendersStoredValidationFailuresWithFieldPointers() {
    DomainException exception =
        new DomainException(
            ErrorCode.VALIDATION_FAILED,
            "The request has 1 invalid field.",
            List.of(new FieldViolation("amountMinor", "must be positive")));

    Response response = renderer.render(exception);

    String expected =
        new String(
            problemWriter.toBytes(
                Problem.of(
                    ProblemType.VALIDATION_FAILED,
                    exception.detail(),
                    List.of(
                        ProblemResponseWriter.ErrorItem.pointer(
                            "amountMinor", "must be positive")))),
            StandardCharsets.UTF_8);
    assertThat(response.status()).isEqualTo(400);
    assertThat(response.contentType()).isEqualTo(ProblemResponseWriter.PROBLEM_JSON.toString());
    assertThat(response.body()).isEqualTo(expected);
  }
}
