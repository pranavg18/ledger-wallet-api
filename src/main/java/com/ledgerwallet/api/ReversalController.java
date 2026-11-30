package com.ledgerwallet.api;

import static com.ledgerwallet.api.ProblemType.ADMIN_TOKEN_INVALID;
import static com.ledgerwallet.api.ProblemType.ALREADY_REVERSED;
import static com.ledgerwallet.api.ProblemType.CANNOT_REVERSE_REVERSAL;
import static com.ledgerwallet.api.ProblemType.CONCURRENCY_RETRY_EXHAUSTED;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_KEY_INVALID;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_KEY_MISSING;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_KEY_REUSED;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_REQUEST_IN_PROGRESS;
import static com.ledgerwallet.api.ProblemType.INSUFFICIENT_FUNDS;
import static com.ledgerwallet.api.ProblemType.INTERNAL_ERROR;
import static com.ledgerwallet.api.ProblemType.NOT_ACCEPTABLE;
import static com.ledgerwallet.api.ProblemType.TRANSACTION_NOT_FOUND;
import static com.ledgerwallet.api.ProblemType.UNSUPPORTED_MEDIA_TYPE;
import static com.ledgerwallet.api.ProblemType.VALIDATION_FAILED;

import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.RetryOnConcurrencyFailure;
import com.ledgerwallet.service.ReversalService;
import com.ledgerwallet.service.StoredResponseRenderer;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** {@code POST /api/v1/transactions/{transactionId}/reversals} (FR-4.2 to FR-4.4). */
@RestController
@RequestMapping(
    path = "/api/v1/transactions/{transactionId}/reversals",
    produces = MediaType.APPLICATION_JSON_VALUE)
public class ReversalController {

  private final ReversalService reversals;
  private final IdempotencyService idempotency;
  private final RetryOnConcurrencyFailure retry;
  private final RequestFingerprint fingerprints;
  private final StoredResponseRenderer renderer;
  private final JsonMapper jsonMapper;

  public ReversalController(
      ReversalService reversals,
      IdempotencyService idempotency,
      RetryOnConcurrencyFailure retry,
      RequestFingerprint fingerprints,
      StoredResponseRenderer renderer,
      JsonMapper jsonMapper) {
    this.reversals = reversals;
    this.idempotency = idempotency;
    this.retry = retry;
    this.fingerprints = fingerprints;
    this.renderer = renderer;
    this.jsonMapper = jsonMapper;
  }

  /** Reverses the transaction and returns or replays the byte-identical 201 response. */
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  @SecurityRequirement(name = ReconciliationController.ADMIN_TOKEN_SCHEME)
  @ApiResponse(
      responseCode = "201",
      description = "Created, or a replay of the original response",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_JSON_VALUE,
              schema = @Schema(implementation = TransactionResponse.class)))
  @IdempotentOperation(replayableStatuses = {201, 404, 409, 422})
  @ProblemResponses({
    VALIDATION_FAILED,
    IDEMPOTENCY_KEY_MISSING,
    IDEMPOTENCY_KEY_INVALID,
    ADMIN_TOKEN_INVALID,
    TRANSACTION_NOT_FOUND,
    NOT_ACCEPTABLE,
    IDEMPOTENCY_REQUEST_IN_PROGRESS,
    ALREADY_REVERSED,
    UNSUPPORTED_MEDIA_TYPE,
    CANNOT_REVERSE_REVERSAL,
    INSUFFICIENT_FUNDS,
    IDEMPOTENCY_KEY_REUSED,
    INTERNAL_ERROR,
    CONCURRENCY_RETRY_EXHAUSTED
  })
  public ResponseEntity<byte[]> reverse(
      @PathVariable UUID transactionId,
      @Valid @RequestBody ReversalRequest body,
      HttpServletRequest request) {
    String key = (String) request.getAttribute(IdempotencyKeyInterceptor.REQUEST_ATTRIBUTE);
    byte[] fingerprint =
        fingerprints.compute("POST", request.getRequestURI(), jsonMapper.writeValueAsBytes(body));
    IdempotencyService.Result result =
        retry.execute(() ->
            idempotency.execute(
                key,
                fingerprint,
                () ->
                    renderer.renderTransaction(
                        reversals.reverse(transactionId, body.reason(), key))));
    return MoneyMovementResponse.from(result, request, jsonMapper);
  }
}
