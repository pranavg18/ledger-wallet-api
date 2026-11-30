package com.ledgerwallet.api;

import com.ledgerwallet.domain.Entry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * One ledger entry ({@code Entry} in {@code docs/openapi.yaml}). The HMAC and {@code seq} stay
 * internal.
 *
 * @param systemAccount true on a system funding account's side (FR-1.7)
 * @param amountMinor signed: negative is money out, positive money in (TBD-2)
 * @param createdAt the time of the entry's transaction
 */
@Schema(
    requiredProperties = {
      "id",
      "transactionId",
      "walletId",
      "systemAccount",
      "amountMinor",
      "currency",
      "createdAt"
    })
public record EntryResponse(
    UUID id,
    UUID transactionId,
    UUID walletId,
    boolean systemAccount,
    long amountMinor,
    @Schema(pattern = "^[A-Z]{3}$") String currency,
    Instant createdAt) {

  static EntryResponse of(Entry entry, boolean systemAccount, Instant createdAt) {
    return new EntryResponse(
        entry.id(),
        entry.transactionId(),
        entry.walletId(),
        systemAccount,
        entry.amount().minorUnits(),
        entry.amount().currency().getCurrencyCode(),
        createdAt);
  }
}
