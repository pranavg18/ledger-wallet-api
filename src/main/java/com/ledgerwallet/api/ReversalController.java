package com.ledgerwallet.api;

import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.IdempotencyService.Response;
import com.ledgerwallet.service.RetryOnConcurrencyFailure;
import com.ledgerwallet.service.ReversalService;
import com.ledgerwallet.service.StoredResponseRenderer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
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
    Response response = result.response();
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
