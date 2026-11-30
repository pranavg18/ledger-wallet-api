package com.ledgerwallet.service;

import com.ledgerwallet.domain.ErrorCode;
import java.util.Objects;

/**
 * Executes a money-moving request once per idempotency key and replays its first stored response
 * (FR-2.2 to FR-2.7).
 *
 * <p>The key is global across endpoints. The fingerprint is SHA-256 over the HTTP method, request
 * path and canonical JSON body (FR-2.10). The operation, its ledger writes, and any stored response
 * are handled in a new READ COMMITTED transaction (ADR-0006, ADR-0007). A concurrent request with
 * the same key throws {@code IDEMPOTENCY_REQUEST_IN_PROGRESS} without waiting (FR-2.5). A key used
 * with a different fingerprint throws {@code IDEMPOTENCY_KEY_REUSED}; neither error is stored.
 * {@link RetryOnConcurrencyFailure} wraps this complete transaction from the outside.
 *
 * <p>Only a returned response with status 201 is stored directly. A business rejection is stored
 * only when the action throws a {@link com.ledgerwallet.domain.DomainException} whose {@link
 * ErrorCode} is listed by {@link #isStored(ErrorCode)}; the service renders that error and stores
 * the exact response body and content type (FR-2.3, FR-2.6). Returned 404, 409 and 422 responses
 * are not stored. Other statuses are returned without storage. A replay returns the same status,
 * content type and body, with {@link Result#replayed()} set to {@code true}; the API layer uses
 * that flag to add {@code Idempotent-Replayed: true}. Records are retained for at least 24 hours
 * (FR-2.7).
 */
public interface IdempotencyService {

  /**
   * Looks up or executes an operation under {@code key} in its own READ COMMITTED transaction. The
   * implementation rolls back to a savepoint for every non-201 action result. If the action throws
   * a stored {@code DomainException}, it rolls back to the savepoint, renders the problem, and
   * stores the resulting response in the same transaction. Other exceptions roll back the whole
   * transaction. The retry wrapper must be outside this method so every attempt gets a new
   * transaction (ADR-0006, ADR-0007).
   *
   * @param key a validated, printable-ASCII key of 1 to 255 characters (FR-2.2)
   * @param fingerprint the SHA-256 request fingerprint (exactly 32 bytes; FR-2.10)
   * @param action performs the business operation and returns its response; business rejections
   *     must be thrown as {@code DomainException}, not assembled as HTTP responses
   * @return the response to send and whether it was replayed
   */
  Result execute(String key, byte[] fingerprint, Action action);

  /**
   * Whether the given domain error is a completed business rejection covered by FR-2.6.
   *
   * <p>This is intentionally based on the domain code, not HTTP status: the in-progress 409 and
   * reused-key 422 are errors from the idempotency protocol and must never be stored.
   */
  static boolean isStored(ErrorCode code) {
    return switch (Objects.requireNonNull(code, "code")) {
      case USER_NOT_FOUND,
          WALLET_NOT_FOUND,
          TRANSACTION_NOT_FOUND,
          EMAIL_ALREADY_EXISTS,
          WALLET_ALREADY_EXISTS,
          ALREADY_REVERSED,
          SAME_WALLET,
          CURRENCY_MISMATCH,
          INSUFFICIENT_FUNDS,
          CANNOT_REVERSE_REVERSAL ->
          true;
      case VALIDATION_FAILED,
          IDEMPOTENCY_REQUEST_IN_PROGRESS,
          IDEMPOTENCY_KEY_REUSED,
          CONCURRENCY_RETRY_EXHAUSTED ->
          false;
    };
  }

  /** Produces the response for a request that has no completed record yet. */
  @FunctionalInterface
  interface Action {

    /** Returns a response; business rejections are thrown as {@code DomainException}. */
    Response run();
  }

  /** Response data persisted for cacheable outcomes and reproduced unchanged on replay. */
  record Response(int status, String contentType, String body) {

    public Response {
      if (status < 100 || status > 599) {
        throw new IllegalArgumentException("status must be between 100 and 599");
      }
      Objects.requireNonNull(contentType, "contentType");
      Objects.requireNonNull(body, "body");
    }
  }

  /** Result returned to the caller; {@code replayed} controls the replay response header. */
  record Result(Response response, boolean replayed) {}
}
