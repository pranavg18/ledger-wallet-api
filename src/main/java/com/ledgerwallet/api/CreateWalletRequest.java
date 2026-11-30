package com.ledgerwallet.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * Body of {@code POST /api/v1/users/{userId}/wallets} (FR-1.2).
 *
 * @param currency an ISO 4217 code; whether it's supported is the service's check
 */
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public record CreateWalletRequest(
    @NotNull @Pattern(regexp = "^[A-Z]{3}$", message = "must be a three-letter ISO 4217 code")
        String currency) {}
