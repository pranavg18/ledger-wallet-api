package com.ledgerwallet.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** Body of {@code POST /api/v1/transfers} (FR-2.1, FR-2.8). */
@Schema(
    additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
    requiredProperties = {"sourceWalletId", "destinationWalletId", "amountMinor", "currency"})
public record TransferRequest(
    @NotNull UUID sourceWalletId,
    @NotNull UUID destinationWalletId,
    @Min(1) @Max(1_000_000_000_000L) long amountMinor,
    @NotNull @Pattern(regexp = "^[A-Z]{3}$", message = "must be a three-letter ISO 4217 code")
        String currency,
    @Schema(types = {"string", "null"}) @Size(max = 255) String description) {}
