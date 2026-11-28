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
   * Returns the HMAC for {@code entry}, chained to {@code previousHash}.
   *
   * <p>There are two callers, and they pass different previous hashes:
   *
   * <ul>
   *   <li><b>Posting</b> (ADR-0006 §3 step 4): the stored {@code hmac} of the wallet's entry with
   *       {@code seq - 1}, or {@link #genesis()} for {@code seq} 1.
   *   <li><b>Verification</b> (ADR-0008 §4): the stored {@code hmac} of the previous
   *       <em>surviving</em> row in {@code seq} order, or {@link #genesis()} for the first
   *       surviving row. After an interior deletion that row's {@code seq} can be below {@code seq
   *       - 1}, and after the first rows are deleted the first surviving {@code seq} can be above
   *       1.
   * </ul>
   *
   * <p>So this method never compares {@code entry.seq()} with {@code previousHash}. It only
   * computes. Sequence continuity is {@code HashChainService}'s check, and a gap is reported there
   * as {@code HASH_CHAIN_BROKEN} on the surviving entry, never thrown from here.
   *
   * @param entry the entry and transaction fields to cover
   * @param previousHash the hash to chain to, as described above; exactly {@value #HASH_LENGTH}
   *     bytes
   * @return a new array of {@value #HASH_LENGTH} bytes
   * @throws IllegalArgumentException only if {@code previousHash} is not {@value #HASH_LENGTH}
   *     bytes long
   */
  byte[] hash(EntryHashInput entry, byte[] previousHash);

  /** Returns a fresh copy of each chain's starting value: {@value #HASH_LENGTH} zero bytes. */
  static byte[] genesis() {
    return new byte[HASH_LENGTH];
  }
}
