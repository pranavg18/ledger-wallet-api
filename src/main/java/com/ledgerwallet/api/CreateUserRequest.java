package com.ledgerwallet.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/users} (FR-1.1), matching {@code CreateUserRequest} in {@code
 * docs/openapi.yaml}.
 *
 * @param name 1 to 100 characters
 * @param email trimmed before use; the trimmed address has at most 254 characters, exactly one
 *     {@code @} with text on each side, and no spaces
 */
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public record CreateUserRequest(
    @NotNull @Size(min = 1, max = 100) String name,
    @NotNull
        @Pattern(
            regexp = "^\\s*(?=[^\\s]{1,254}\\s*$)[^@\\s]+@[^@\\s]+\\s*$",
            message = "must be a valid email address of at most 254 characters")
        String email) {}
