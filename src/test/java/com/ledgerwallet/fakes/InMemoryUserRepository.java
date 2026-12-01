package com.ledgerwallet.fakes;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.User;
import com.ledgerwallet.repository.UserRepository;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** In-memory {@link UserRepository} for service unit tests (SE-6), with the email rule. */
public class InMemoryUserRepository implements UserRepository {

  private final Map<UUID, User> users = new LinkedHashMap<>();

  @Override
  public void insert(User user) {
    String email = user.email().toLowerCase(Locale.ROOT);
    if (users.values().stream().anyMatch(u -> u.email().toLowerCase(Locale.ROOT).equals(email))) {
      throw new DomainException(ErrorCode.EMAIL_ALREADY_EXISTS, "The email is already registered.");
    }
    users.put(user.id(), user);
  }

  @Override
  public Optional<User> findById(UUID id) {
    return Optional.ofNullable(users.get(id));
  }
}
