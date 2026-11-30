package com.ledgerwallet.api;

import com.ledgerwallet.domain.User;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A user as the API returns it ({@code User} in {@code docs/openapi.yaml}, FR-1.1). */
@Schema(requiredProperties = {"id", "name", "email", "createdAt"})
public record UserResponse(
    UUID id,
    String name,
    @Schema(maxLength = 254, pattern = "^[^@\\s]+@[^@\\s]+$") String email,
    Instant createdAt) {

  static UserResponse of(User user) {
    return new UserResponse(user.id(), user.name(), user.email(), user.createdAt());
  }
}
