package com.ledgerwallet.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A wallet owner (FR-1.1).
 *
 * @param id UUID v4 from {@code IdGenerator} (ADR-0005 §5)
 * @param name 1 to 100 characters, checked by the API
 * @param email trimmed, unique ignoring case ({@code users_email_lower_key})
 * @param createdAt from {@code Clock}, truncated to microseconds
 */
public record User(UUID id, String name, String email, Instant createdAt) {

  public User {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(email, "email");
    Objects.requireNonNull(createdAt, "createdAt");
  }
}
