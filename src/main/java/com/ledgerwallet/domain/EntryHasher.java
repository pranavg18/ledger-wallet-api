package com.ledgerwallet.domain;

/**
 * Computes the FR-4.6 HMAC-SHA-256 that links a ledger entry to the previous entry of its wallet.
 *
 * <p>The message format is fixed by ADR-0008 §3 (tag {@code LWC1}, then the previous hash, then
 * each field in a fixed order and encoding) and must not change once entries exist. The key comes
 * from {@code LEDGER_HMAC_KEY} and is injected into the implementation. It is never stored or
 * logged (NFR-SEC-3).
 *
 * <p>Implementations must be safe to call from several threads at once, because postings on
 * disjoint wallets run in parallel (FR-3.5). A {@code javax.crypto.Mac} is stateful, so they create
 * one per call and never share one (brain note {@code hmac-sha256-in-java-jca}).
 *
 * <p>Called by the posting engine inside the wallet lock (ADR-0006 §3) and by {@code
 * HashChainService} when it verifies a chain (FR-5.5).
 */
public interface EntryHasher {

  /** Length in bytes of every hash, and of the starting value. */
  int HASH_LENGTH = 32;

  /**
   * Returns the HMAC for {@code entry}.
   *
   * @param entry the entry and transaction fields to cover
   * @param previousHash the stored {@code hmac} of the same wallet's entry with {@code seq - 1}, or
   *     {@link #genesis()} when {@code seq} is 1; exactly {@value #HASH_LENGTH} bytes
   * @return a new array of {@value #HASH_LENGTH} bytes
   * @throws IllegalArgumentException if {@code previousHash} has the wrong length
   */
  byte[] hash(EntryHashInput entry, byte[] previousHash);

  /** Returns a fresh copy of each chain's starting value: {@value #HASH_LENGTH} zero bytes. */
  static byte[] genesis() {
    return new byte[HASH_LENGTH];
  }
}
