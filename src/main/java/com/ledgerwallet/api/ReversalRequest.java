package com.ledgerwallet.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/v1/transactions/{transactionId}/reversals} (FR-4.2). */
public record ReversalRequest(@NotNull @Size(min = 1, max = 255) String reason) {}
