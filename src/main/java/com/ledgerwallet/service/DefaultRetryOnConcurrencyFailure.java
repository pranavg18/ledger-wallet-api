package com.ledgerwallet.service;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import java.sql.SQLException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Retries the complete idempotency transaction after serialization failures and deadlocks. */
@Component
public final class DefaultRetryOnConcurrencyFailure implements RetryOnConcurrencyFailure {

  private static final int MAX_ATTEMPTS = 4;
  private static final String EXHAUSTED_DETAIL =
      "The operation could not complete due to contention.";

  @Override
  public <T> T execute(Supplier<T> work) {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      try {
        return work.get();
      } catch (RuntimeException exception) {
        if (!isRetryable(exception)) {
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

  private static boolean isRetryable(Throwable failure) {
    for (Throwable current = failure; current != null; current = current.getCause()) {
      if (current instanceof SQLException sqlException) {
        for (SQLException sql = sqlException; sql != null; sql = sql.getNextException()) {
          if ("40001".equals(sql.getSQLState()) || "40P01".equals(sql.getSQLState())) {
            return true;
          }
        }
      }
    }
    return false;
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
