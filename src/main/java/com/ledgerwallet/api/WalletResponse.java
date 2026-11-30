package com.ledgerwallet.api;

import com.ledgerwallet.domain.Wallet;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A user wallet with its cached balance ({@code Wallet} in {@code docs/openapi.yaml}, FR-1.4). */
@Schema(requiredProperties = {"id", "userId", "currency", "balanceMinor", "createdAt"})
public record WalletResponse(
    UUID id,
    UUID userId,
    @Schema(pattern = "^[A-Z]{3}$") String currency,
    @Schema(minimum = "0") long balanceMinor,
    Instant createdAt) {

  static WalletResponse of(Wallet wallet) {
    return new WalletResponse(
        wallet.id(),
        wallet.userId(),
        wallet.currency().getCurrencyCode(),
        wallet.balance().minorUnits(),
        wallet.createdAt());
  }
}
