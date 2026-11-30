package com.ledgerwallet.api;

import com.ledgerwallet.service.IdempotencyService.Result;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Returns the stored response and supplies correlation for money request logging (NFR-OBS-2). */
final class MoneyMovementResponse {

  private static final Logger LOG = LoggerFactory.getLogger(MoneyMovementResponse.class);

  private MoneyMovementResponse() {}

  static ResponseEntity<byte[]> from(
      Result result, HttpServletRequest request, JsonMapper jsonMapper) {
    var response = result.response();
    byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
    if (response.status() == HttpStatus.CREATED.value()) {
      try {
        UUID transactionId = UUID.fromString(jsonMapper.readTree(body).path("id").asString());
        MoneyRequestLoggingFilter.setTransactionId(request, transactionId);
      } catch (JacksonException | IllegalArgumentException ex) {
        // A logging failure must not change an already committed response.
        LOG.warn("Could not determine the committed transaction ID for request logging");
      }
    }
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.parseMediaType(response.contentType()));
    if (result.replayed()) {
      headers.set("Idempotent-Replayed", "true");
    }
    return ResponseEntity.status(response.status()).headers(headers).body(body);
  }
}
