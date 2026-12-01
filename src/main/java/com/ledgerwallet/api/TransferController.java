package com.ledgerwallet.api;

import static com.ledgerwallet.api.ProblemType.CONCURRENCY_RETRY_EXHAUSTED;
import static com.ledgerwallet.api.ProblemType.CURRENCY_MISMATCH;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_KEY_INVALID;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_KEY_MISSING;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_KEY_REUSED;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_REQUEST_IN_PROGRESS;
import static com.ledgerwallet.api.ProblemType.INSUFFICIENT_FUNDS;
import static com.ledgerwallet.api.ProblemType.INTERNAL_ERROR;
import static com.ledgerwallet.api.ProblemType.NOT_ACCEPTABLE;
import static com.ledgerwallet.api.ProblemType.SAME_WALLET;
import static com.ledgerwallet.api.ProblemType.UNSUPPORTED_MEDIA_TYPE;
import static com.ledgerwallet.api.ProblemType.VALIDATION_FAILED;
import static com.ledgerwallet.api.ProblemType.WALLET_NOT_FOUND;

import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.RetryOnConcurrencyFailure;
import com.ledgerwallet.service.StoredResponseRenderer;
import com.ledgerwallet.service.TransferService;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** {@code POST /api/v1/transfers} (FR-2.1 to FR-2.9). */
@RestController
@RequestMapping(path = "/api/v1/transfers", produces = MediaType.APPLICATION_JSON_VALUE)
public class TransferController {

  private final TransferService transfers;
  private final IdempotencyService idempotency;
  private final RetryOnConcurrencyFailure retry;
  private final RequestFingerprint fingerprints;
  private final StoredResponseRenderer renderer;
  private final JsonMapper jsonMapper;

  public TransferController(
      TransferService transfers,
      IdempotencyService idempotency,
      RetryOnConcurrencyFailure retry,
      RequestFingerprint fingerprints,
      StoredResponseRenderer renderer,
      JsonMapper jsonMapper) {
    this.transfers = transfers;
    this.idempotency = idempotency;
    this.retry = retry;
    this.fingerprints = fingerprints;
    this.renderer = renderer;
    this.jsonMapper = jsonMapper;
  }

  /** Executes the transfer and returns or replays the byte-identical 201 response. */
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  @ApiResponse(
      responseCode = "201",
      description = "Created, or a replay of the original response",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_JSON_VALUE,
              schema = @Schema(implementation = TransactionResponse.class)))
  @IdempotentOperation(replayableStatuses = {201, 404, 422})
  @ProblemResponses({
    VALIDATION_FAILED,
    IDEMPOTENCY_KEY_MISSING,
    IDEMPOTENCY_KEY_INVALID,
    WALLET_NOT_FOUND,
    NOT_ACCEPTABLE,
    IDEMPOTENCY_REQUEST_IN_PROGRESS,
    UNSUPPORTED_MEDIA_TYPE,
    SAME_WALLET,
    CURRENCY_MISMATCH,
    INSUFFICIENT_FUNDS,
    IDEMPOTENCY_KEY_REUSED,
    INTERNAL_ERROR,
    CONCURRENCY_RETRY_EXHAUSTED
  })
  public ResponseEntity<byte[]> transfer(
      @Valid @RequestBody TransferRequest body, HttpServletRequest request) {
    String key = (String) request.getAttribute(IdempotencyKeyInterceptor.REQUEST_ATTRIBUTE);
    byte[] canonicalInput = jsonMapper.writeValueAsBytes(body);
    byte[] fingerprint = fingerprints.compute("POST", request.getRequestURI(), canonicalInput);
    IdempotencyService.Result result =
        retry.execute(() ->
            idempotency.execute(
                key,
                fingerprint,
                () ->
                    renderer.renderTransaction(
                        transfers.transfer(
                            body.sourceWalletId(),
                            body.destinationWalletId(),
                            body.amountMinor(),
                            body.currency(),
                            body.description(),
                            key))));
    return MoneyMovementResponse.from(result, request, jsonMapper);
  }
}
