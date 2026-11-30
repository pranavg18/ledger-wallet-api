package com.ledgerwallet.api;

import static com.ledgerwallet.api.ProblemType.CONCURRENCY_RETRY_EXHAUSTED;
import static com.ledgerwallet.api.ProblemType.CURRENCY_MISMATCH;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_KEY_INVALID;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_KEY_MISSING;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_KEY_REUSED;
import static com.ledgerwallet.api.ProblemType.IDEMPOTENCY_REQUEST_IN_PROGRESS;
import static com.ledgerwallet.api.ProblemType.INTERNAL_ERROR;
import static com.ledgerwallet.api.ProblemType.NOT_ACCEPTABLE;
import static com.ledgerwallet.api.ProblemType.UNSUPPORTED_MEDIA_TYPE;
import static com.ledgerwallet.api.ProblemType.VALIDATION_FAILED;
import static com.ledgerwallet.api.ProblemType.WALLET_NOT_FOUND;

import com.ledgerwallet.service.DepositService;
import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.IdempotencyService.Response;
import com.ledgerwallet.service.RetryOnConcurrencyFailure;
import com.ledgerwallet.service.StoredResponseRenderer;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /api/v1/deposits} (FR-1.6): funds a wallet from its currency's system account, once
 * per {@code Idempotency-Key} (FR-2.2 to FR-2.7).
 *
 * <p>The same shape as {@code POST /api/v1/transfers}. The retry wrapper runs outside the
 * idempotency transaction, so each attempt gets a fresh one after a serialization failure or a
 * deadlock (FR-3.4, ADR-0006, ADR-0007). A replay returns the stored status, content type and bytes
 * with {@code Idempotent-Replayed: true}.
 */
@RestController
@RequestMapping(path = "/api/v1/deposits", produces = MediaType.APPLICATION_JSON_VALUE)
public class DepositController {

  private final DepositService deposits;
  private final IdempotencyService idempotency;
  private final RetryOnConcurrencyFailure retry;
  private final RequestFingerprint fingerprints;
  private final StoredResponseRenderer renderer;
  private final JsonMapper jsonMapper;

  public DepositController(
      DepositService deposits,
      IdempotencyService idempotency,
      RetryOnConcurrencyFailure retry,
      RequestFingerprint fingerprints,
      StoredResponseRenderer renderer,
      JsonMapper jsonMapper) {
    this.deposits = deposits;
    this.idempotency = idempotency;
    this.retry = retry;
    this.fingerprints = fingerprints;
    this.renderer = renderer;
    this.jsonMapper = jsonMapper;
  }

  /**
   * Posts the deposit and returns, or replays, its 201 with both entries. 404 {@code
   * WALLET_NOT_FOUND} and 422 {@code CURRENCY_MISMATCH} are stored and replayed too (FR-2.6).
   */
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
    CURRENCY_MISMATCH,
    IDEMPOTENCY_KEY_REUSED,
    INTERNAL_ERROR,
    CONCURRENCY_RETRY_EXHAUSTED
  })
  public ResponseEntity<byte[]> deposit(
      @Valid @RequestBody DepositRequest body, HttpServletRequest request) {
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
                        deposits.deposit(
                            body.walletId(),
                            body.amountMinor(),
                            body.currency(),
                            body.description(),
                            key))));
    Response response = result.response();
    if (response.status() == HttpStatus.CREATED.value()) {
      // The stored 201 is a Transaction, so its id is the posted one, replay or not (NFR-OBS-2).
      MoneyRequestLoggingFilter.setTransactionId(
          request, UUID.fromString(jsonMapper.readTree(response.body()).get("id").asString()));
    }
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.parseMediaType(response.contentType()));
    if (result.replayed()) {
      headers.set("Idempotent-Replayed", "true");
    }
    return ResponseEntity.status(response.status())
        .headers(headers)
        .body(response.body().getBytes(StandardCharsets.UTF_8));
  }
}
