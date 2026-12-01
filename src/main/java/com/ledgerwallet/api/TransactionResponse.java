package com.ledgerwallet.api;

import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.service.TransactionService.TransactionView;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A ledger transaction as the API returns it ({@code Transaction} in {@code docs/openapi.yaml},
 * FR-4.7). Also the body of a deposit, transfer or reversal's 201.
 *
 * @param description the description, or a reversal's reason
 * @param reversesTransactionId set only on a {@code REVERSAL}
 */
@Schema(requiredProperties = {"id", "type", "entries", "createdAt"})
public record TransactionResponse(
    UUID id,
    @Schema(allowableValues = {"DEPOSIT", "TRANSFER", "REVERSAL"}) String type,
    @Schema(types = {"string", "null"}) String description,
    @Schema(
            types = {"string", "null"},
            format = "uuid")
        UUID reversesTransactionId,
    @ArraySchema(minItems = 2) List<EntryResponse> entries,
    Instant createdAt) {

  static TransactionResponse of(TransactionView view) {
    LedgerTransaction tx = view.transaction();
    return new TransactionResponse(
        tx.id(),
        tx.type().name(),
        tx.description(),
        tx.reversesTransactionId(),
        tx.entries().stream()
            .map(e -> EntryResponse.of(e, view.isSystemAccount(e), tx.createdAt()))
            .toList(),
        tx.createdAt());
  }
}
