package com.ledgerwallet.repository;

import java.sql.SQLException;
import org.springframework.stereotype.Component;

/** Classifies PostgreSQL serialization failures and deadlocks (FR-3.4, ADR-0006). */
@Component
public final class PostgresConcurrencyFailureClassifier implements ConcurrencyFailureClassifier {

  @Override
  public boolean isRetryable(Throwable failure) {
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
}
