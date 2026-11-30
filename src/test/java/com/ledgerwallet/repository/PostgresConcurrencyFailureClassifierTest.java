package com.ledgerwallet.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/**
 * Verifies which PostgreSQL failures the FR-3.4 retry may repeat. Drivers can report the real error
 * on {@link SQLException#getNextException()} rather than on the exception itself, for example after
 * a failed batch, so the classifier must read both chains (ADR-0006 §4).
 */
class PostgresConcurrencyFailureClassifierTest {

  private final PostgresConcurrencyFailureClassifier classifier =
      new PostgresConcurrencyFailureClassifier();

  /** FR-3.4: a serialization failure reported only on the next exception is retried. */
  @Test
  void retriesASqlStateFoundOnlyOnTheNextException() {
    SQLException batch = new SQLException("batch entry failed", (String) null);
    batch.setNextException(new SQLException("could not serialize access", "40001"));

    assertThat(classifier.isRetryable(batch)).isTrue();
  }

  /** FR-3.4: the next-exception chain is also read when the SQLException is wrapped. */
  @Test
  void findsADeadlockOnTheNextExceptionOfAWrappedCause() {
    SQLException batch = new SQLException("batch entry failed", (String) null);
    batch.setNextException(new SQLException("deadlock detected", "40P01"));

    assertThat(classifier.isRetryable(new IllegalStateException("wrapped", batch))).isTrue();
  }

  /** FR-3.4, ADR-0006 §4: 55P03 and the other class 40 codes are never retried, in either chain. */
  @Test
  void ignoresNonRetryableCodesInEitherChain() {
    SQLException lockNotAvailable = new SQLException("lock not available", "55P03");
    lockNotAvailable.setNextException(
        new SQLException("transaction integrity constraint violation", "40002"));
    lockNotAvailable
        .getNextException()
        .setNextException(new SQLException("statement completion unknown", "40003"));

    assertThat(classifier.isRetryable(lockNotAvailable)).isFalse();
  }

  /** FR-3.4: failures that are not SQL errors at all are not retried. */
  @Test
  void ignoresFailuresWithoutAnySqlException() {
    assertThat(classifier.isRetryable(new IllegalStateException("not a database error"))).isFalse();
    assertThat(classifier.isRetryable(null)).isFalse();
  }
}
