package com.ledgerwallet.repository;

/** Signals the rare idempotency primary-key race that ADR-0007 retries once. */
public final class IdempotencyRecordAlreadyExistsException extends RuntimeException {

  public IdempotencyRecordAlreadyExistsException(Throwable cause) {
    super("An idempotency response for this key was concurrently recorded.", cause);
  }
}
