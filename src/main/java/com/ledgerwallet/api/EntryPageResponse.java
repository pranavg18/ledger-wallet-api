package com.ledgerwallet.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * One page of {@code GET /api/v1/wallets/{walletId}/entries}, newest first (FR-1.5).
 *
 * @param items the entries of this page
 * @param nextCursor pass as {@code cursor} for the next page; {@code null} on the last page
 */
@Schema(requiredProperties = {"items"})
public record EntryPageResponse(
    List<EntryResponse> items, @Schema(types = {"string", "null"}) String nextCursor) {}
