package com.ledgerwallet.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * The body of {@code POST /api/v1/deposits} ({@code DepositRequest} in {@code docs/openapi.yaml},
 * FR-1.6). Unknown fields, fractional amounts and strings for numbers are rejected before this is
 * built (NFR-SEC-1, NFR-SEC-2).
 *
 * @param amountMinor 1 to 10¹² minor units (NFR-SEC-2)
 * @param currency the code checked against ISO 4217 and the wallet by {@code DepositService}
 * @param description optional, up to 255 characters
 */
@Schema(
    additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
    requiredProperties = {"walletId", "amountMinor", "currency"})
public record DepositRequest(
    @NotNull UUID walletId,
    @Min(1) @Max(1_000_000_000_000L) long amountMinor,
    @NotNull @Pattern(regexp = "^[A-Z]{3}$", message = "must be a three-letter ISO 4217 code")
        String currency,
    @Schema(types = {"string", "null"}) @Size(max = 255) String description) {}
