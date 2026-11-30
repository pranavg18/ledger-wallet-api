package com.ledgerwallet.api;

import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.IdempotencyService.Response;
import com.ledgerwallet.service.RetryOnConcurrencyFailure;
import com.ledgerwallet.service.StoredResponseRenderer;
import com.ledgerwallet.service.TransferService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpHeaders;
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
