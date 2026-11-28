package com.ledgerwallet.service;

import com.ledgerwallet.domain.Discrepancy;
import java.util.List;
import java.util.UUID;

/**
 * Verifies a wallet's FR-4.6 hash chain for reconciliation (FR-5.5).
 *
 * <p>The walk follows ADR-0008 §4. It reads the wallet's entries in {@code seq} order. Each entry
 * must have {@code seq} 1, then previous + 1, and its HMAC is recomputed using the <em>stored</em>
 * previous HMAC, so one tampered entry is reported once and not as a cascade. A wallet's newest
 * entries being deleted can't be detected (FR-4.6).
 */
public interface HashChainService {

  /**
   * Returns one {@code HASH_CHAIN_BROKEN} discrepancy per broken entry of {@code walletId}, or an
   * empty list if the chain is intact or the wallet has no entries.
   *
   * <p>Must run inside the caller's single read-only REPEATABLE READ transaction, so every check of
   * one report reads the same snapshot (FR-5.1). It never writes.
   *
   * @param walletId any wallet, system accounts included
   */
  List<Discrepancy> verify(UUID walletId);
}
