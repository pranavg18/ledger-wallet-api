package com.ledgerwallet.service;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.repository.ConcurrencyFailureClassifier;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Retries the complete idempotency transaction after serialization failures and deadlocks. */
@Component
public final class DefaultRetryOnConcurrencyFailure implements RetryOnConcurrencyFailure {

  private static final int MAX_ATTEMPTS = 4;
  private static final String EXHAUSTED_DETAIL =
      "The operation could not complete due to contention.";

  private final ConcurrencyFailureClassifier failures;

  public DefaultRetryOnConcurrencyFailure(ConcurrencyFailureClassifier failures) {
    this.failures = failures;
  }

  @Override
  public <T> T execute(Supplier<T> work) {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      try {
        return work.get();
      } catch (RuntimeException exception) {
        if (!failures.isRetryable(exception)) {
          throw exception;
        }
        if (attempt == MAX_ATTEMPTS) {
          throw new DomainException(ErrorCode.CONCURRENCY_RETRY_EXHAUSTED, EXHAUSTED_DETAIL);
        }
        pause();
      }
    }
    throw new IllegalStateException("unreachable retry state");
  }

  private static void pause() {
    try {
      Thread.sleep(ThreadLocalRandom.current().nextLong(10, 51));
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(
          "Interrupted while retrying a database transaction", exception);
    }
  }
}
