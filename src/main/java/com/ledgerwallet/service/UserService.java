package com.ledgerwallet.service;

import com.ledgerwallet.domain.User;
import com.ledgerwallet.repository.Clock;
import com.ledgerwallet.repository.IdGenerator;
import com.ledgerwallet.repository.UserRepository;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** Creates users (FR-1.1). */
@Service
public class UserService {

  /** Leading and trailing whitespace, as the API's email pattern defines it ({@code \s}). */
  private static final Pattern SURROUNDING_WHITESPACE = Pattern.compile("^\\s+|\\s+$");

  private final UserRepository users;
  private final Clock clock;
  private final IdGenerator ids;

  public UserService(UserRepository users, Clock clock, IdGenerator ids) {
    this.users = users;
    this.clock = clock;
    this.ids = ids;
  }

  /**
   * Creates a user with the email trimmed (FR-1.1). The API has already checked the name and the
   * email's syntax; uniqueness ignoring case is the database's {@code users_email_lower_key}.
   *
   * @throws com.ledgerwallet.domain.DomainException {@code EMAIL_ALREADY_EXISTS} (409)
   */
  public User createUser(String name, String email) {
    User user =
        new User(
            ids.newV4(), name, SURROUNDING_WHITESPACE.matcher(email).replaceAll(""), clock.now());
    users.insert(user);
    return user;
  }
}
