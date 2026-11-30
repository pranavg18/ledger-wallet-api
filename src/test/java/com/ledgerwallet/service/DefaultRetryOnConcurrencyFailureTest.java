package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.repository.PostgresConcurrencyFailureClassifier;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Verifies the retry budget and PostgreSQL failure classification (FR-3.4). */
class DefaultRetryOnConcurrencyFailureTest {

  private final DefaultRetryOnConcurrencyFailure retry =
      new DefaultRetryOnConcurrencyFailure(new PostgresConcurrencyFailureClassifier());

  @Test
  void retriesSerializationFailuresWithFreshWorkUntilSuccess() {
    AtomicInteger attempts = new AtomicInteger();

    String result =
        retry.execute(() -> {
          if (attempts.incrementAndGet() < 4) {
            throw new IllegalStateException(new SQLException("serialization", "40001"));
          }
          return "ok";
        });

    assertThat(result).isEqualTo("ok");
    assertThat(attempts).hasValue(4);
  }

  @Test
  void reportsServiceUnavailableAfterFourRetryableFailures() {
    AtomicInteger attempts = new AtomicInteger();

    assertThatThrownBy(() ->
            retry.execute(() -> {
              attempts.incrementAndGet();
              throw new IllegalStateException(new SQLException("deadlock", "40P01"));
            }))
        .isInstanceOfSatisfying(
            DomainException.class,
            exception ->
                assertThat(exception.code()).isEqualTo(ErrorCode.CONCURRENCY_RETRY_EXHAUSTED));

    assertThat(attempts).hasValue(4);
  }

  @Test
  void doesNotRetryOtherSqlStates() {
    AtomicInteger attempts = new AtomicInteger();

    assertThatThrownBy(() ->
            retry.execute(() -> {
              attempts.incrementAndGet();
              throw new IllegalStateException(new SQLException("locked", "55P03"));
            }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(attempts).hasValue(1);
  }
}
