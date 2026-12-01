package com.ledgerwallet.repository;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.User;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@link UserRepository} over {@code users}, with bound parameters only (ADR-0009, NFR-SEC-6). */
@Repository
public class JdbcUserRepository implements UserRepository {

  private final JdbcClient jdbc;

  public JdbcUserRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(User user) {
    try {
      jdbc.sql(
              """
              INSERT INTO users (id, name, email, created_at)
              VALUES (:id, :name, :email, :createdAt)
              """)
          .param("id", user.id())
          .param("name", user.name())
          .param("email", user.email())
          .param("createdAt", OffsetDateTime.ofInstant(user.createdAt(), ZoneOffset.UTC))
          .update();
    } catch (DuplicateKeyException e) {
      if (PostgresConstraints.is(e, "users_email_lower_key")) {
        throw new DomainException(
            ErrorCode.EMAIL_ALREADY_EXISTS, "The email is already registered.");
      }
      throw e;
    }
  }

  @Override
  public Optional<User> findById(UUID id) {
    return jdbc.sql("SELECT id, name, email, created_at FROM users WHERE id = :id")
        .param("id", id)
        .query((rs, row) ->
            new User(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("email"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant()))
        .optional();
  }
}
