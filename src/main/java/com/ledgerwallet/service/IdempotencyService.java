package com.ledgerwallet.service;

/**
 * Executes a money-moving request once per idempotency key and replays its first stored response
 * (FR-2.2 to FR-2.7).
 *
 * <p>The key is global across endpoints. The fingerprint is SHA-256 over the HTTP method, request
 * path and canonical JSON body (FR-2.10). The operation, its ledger writes, and any cacheable
 * response are handled in the same READ COMMITTED transaction (ADR-0006, ADR-0007). A concurrent
 * request with the same key returns {@code IDEMPOTENCY_REQUEST_IN_PROGRESS} without waiting
 * (FR-2.5).
 *
 * <p>A response with status 201, 404, 409 or 422 is stored with its exact body text and content
 * type (FR-2.3, FR-2.6). Other statuses are returned without storage. A replay returns the same
 * status, content type and body, with {@link Result#replayed()} set to {@code true}; the API layer
 * uses that flag to add {@code Idempotent-Replayed: true}. Records are retained for at least 24
 * hours (FR-2.7).
 */
public interface IdempotencyService {

  /**
   * Looks up or executes an operation under {@code key}.
   *
   * @param key a validated, printable-ASCII key of 1 to 255 characters (FR-2.2)
   * @param fingerprint the SHA-256 request fingerprint (exactly 32 bytes; FR-2.10)
   * @param action produces the response for the first request, including any cacheable business
   *     rejection; non-cacheable failures should propagate as exceptions
   * @return the response to send and whether it was replayed
   */
  Result execute(String key, byte[] fingerprint, Action action);

  /** Produces the response for a request that has no completed record yet. */
  @FunctionalInterface
  interface Action {

    /** Returns the response to send for this execution. */
    Response run();
  }

  /** Response data persisted for cacheable outcomes and reproduced unchanged on replay. */
  record Response(int status, String contentType, String body) {}

  /** Result returned to the caller; {@code replayed} controls the replay response header. */
  record Result(Response response, boolean replayed) {}
}
