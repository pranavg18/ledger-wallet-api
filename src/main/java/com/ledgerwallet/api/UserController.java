package com.ledgerwallet.api;

import static com.ledgerwallet.api.ProblemType.EMAIL_ALREADY_EXISTS;
import static com.ledgerwallet.api.ProblemType.INTERNAL_ERROR;
import static com.ledgerwallet.api.ProblemType.NOT_ACCEPTABLE;
import static com.ledgerwallet.api.ProblemType.UNSUPPORTED_MEDIA_TYPE;
import static com.ledgerwallet.api.ProblemType.VALIDATION_FAILED;

import com.ledgerwallet.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /api/v1/users} (FR-1.1). */
@RestController
@RequestMapping(path = "/api/v1/users", produces = MediaType.APPLICATION_JSON_VALUE)
public class UserController {

  private final UserService users;

  public UserController(UserService users) {
    this.users = users;
  }

  /** Creates a user: 201, 400 on invalid input, 409 {@code EMAIL_ALREADY_EXISTS}. */
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  @ProblemResponses({
    VALIDATION_FAILED,
    NOT_ACCEPTABLE,
    EMAIL_ALREADY_EXISTS,
    UNSUPPORTED_MEDIA_TYPE,
    INTERNAL_ERROR
  })
  public UserResponse create(@Valid @RequestBody CreateUserRequest request) {
    return UserResponse.of(users.createUser(request.name(), request.email()));
  }
}
