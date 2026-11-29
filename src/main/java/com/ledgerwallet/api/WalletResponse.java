package com.ledgerwallet.api;

import com.ledgerwallet.domain.Wallet;
import java.time.Instant;
import java.util.UUID;

/** A user wallet with its cached balance ({@code Wallet} in {@code docs/openapi.yaml}, FR-1.4). */
public record WalletResponse(
    UUID id, UUID userId, String currency, long balanceMinor, Instant createdAt) {

  static WalletResponse of(Wallet wallet) {
    return new WalletResponse(
        wallet.id(),
        wallet.userId(),
        wallet.currency().getCurrencyCode(),
        wallet.balance().minorUnits(),
        wallet.createdAt());
  }
}
