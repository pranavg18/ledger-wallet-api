package com.ledgerwallet.api;

import java.util.List;

/**
 * One page of {@code GET /api/v1/wallets/{walletId}/entries}, newest first (FR-1.5).
 *
 * @param items the entries of this page
 * @param nextCursor pass as {@code cursor} for the next page; {@code null} on the last page
 */
public record EntryPageResponse(List<EntryResponse> items, String nextCursor) {}
