package com.ledgerwallet.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/v1/transactions/{transactionId}/reversals} (FR-4.2). */
@Schema(
    additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
    requiredProperties = "reason")
public record ReversalRequest(@NotNull @Size(min = 1, max = 255) String reason) {}
