package com.ledgerwallet.repository;

import com.ledgerwallet.domain.User;
import java.util.Optional;
import java.util.UUID;

/** Access to {@code users} (FR-1.1, NFR-DB-1). Users are never updated or deleted. */
public interface UserRepository {

  /**
   * Inserts a new user.
   *
   * @throws com.ledgerwallet.domain.DomainException {@code EMAIL_ALREADY_EXISTS} when {@code
   *     users_email_lower_key} rejects the email, ignoring case (FR-1.1, ADR-0010)
   */
  void insert(User user);

  /** Returns the user with this ID, if there is one. */
  Optional<User> findById(UUID id);
}
