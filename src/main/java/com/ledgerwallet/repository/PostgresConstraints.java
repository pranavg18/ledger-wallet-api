package com.ledgerwallet.repository;

import java.util.Optional;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;

/** Reads which named constraint PostgreSQL reported, never the error message (NFR-SEC-5). */
final class PostgresConstraints {

  private PostgresConstraints() {}

  /** Returns the constraint name of the root PostgreSQL error, if it has one. */
  static Optional<String> violated(DataAccessException e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof PSQLException psql && psql.getServerErrorMessage() != null) {
        return Optional.ofNullable(psql.getServerErrorMessage().getConstraint());
      }
    }
    return Optional.empty();
  }

  /** Returns whether {@code e} was raised by the constraint named {@code name}. */
  static boolean is(DataAccessException e, String name) {
    return violated(e).filter(name::equals).isPresent();
  }
}
