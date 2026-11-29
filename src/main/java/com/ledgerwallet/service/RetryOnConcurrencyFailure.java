package com.ledgerwallet.service;

import java.util.function.Supplier;

/** Retries a complete money-moving unit of work after the concurrency failures in FR-3.4. */
public interface RetryOnConcurrencyFailure {

  /**
   * Runs {@code work}, retrying SQLSTATE {@code 40001} and {@code 40P01} up to three times after
   * the first attempt (ADR-0006 §4).
   *
   * <p>Each attempt must start a new transaction; this wrapper therefore sits outside the
   * transaction it retries. Other failures are propagated without retry. Between retries, the
   * implementation waits a random 10 to 50 milliseconds.
   *
   * @param work the full unit of work for one money-moving request
   * @param <T> result type
   * @return the successful result
   * @throws com.ledgerwallet.domain.DomainException with
   *     {@code CONCURRENCY_RETRY_EXHAUSTED} after all attempts fail with a retryable SQLSTATE
   */
  <T> T execute(Supplier<T> work);
}
