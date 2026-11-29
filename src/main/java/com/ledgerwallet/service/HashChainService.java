package com.ledgerwallet.service;

import com.ledgerwallet.domain.Discrepancy;
import java.util.List;
import java.util.UUID;

/**
 * Verifies a wallet's FR-4.6 hash chain for reconciliation (FR-5.5).
 *
 * <p>The walk follows ADR-0008 §4. It reads the wallet's surviving entries in {@code seq} order and
 * owns the sequence check. The first entry must have {@code seq} 1, and each next one previous + 1.
 * Every entry's HMAC is recomputed with {@code EntryHasher}, chained to the <em>stored</em> HMAC of
 * the previous surviving row, or {@code EntryHasher.genesis()} for the first surviving row, even if
 * its {@code seq} is above 1. So one tampered entry is reported once and not as a cascade.
 *
 * <p>A sequence gap or a MAC mismatch on an entry gives one {@code HASH_CHAIN_BROKEN} for that
 * entry, the surviving one after a gap, and the walk continues. Neither ever ends in an exception.
 * A wallet's newest entries being deleted can't be detected (FR-4.6).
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

  /**
   * Verifies every wallet's chain, system accounts included, in one pass over all entries (FR-5.5,
   * NFR-PERF-2). It applies the same rules as {@link #verify(UUID)}, restarting from the starting
   * hash at each new wallet, and returns the findings in wallet then {@code seq} order.
   *
   * <p>Must run inside the caller's read-only REPEATABLE READ transaction (FR-5.1).
   */
  List<Discrepancy> verifyAll();
}
