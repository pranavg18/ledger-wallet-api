package com.ledgerwallet.service;

import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.repository.ReconciliationQueries;
import com.ledgerwallet.repository.ReconciliationQueries.StoredChainEntry;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Walks a wallet's hash chain exactly as ADR-0008 §4 describes (FR-5.5).
 *
 * <p>For each surviving entry, in {@code seq} order:
 *
 * <ol>
 *   <li>the sequence must continue: {@code seq} 1 first, then the previous surviving entry's {@code
 *       seq} + 1;
 *   <li>the HMAC is recomputed with {@link EntryHasher}, chained to the <em>stored</em> HMAC of the
 *       previous surviving row, or {@link EntryHasher#genesis()} for the first one, and compared
 *       with the stored HMAC using {@link MessageDigest#isEqual}.
 * </ol>
 *
 * <p>If either check fails, the entry gets one {@code HASH_CHAIN_BROKEN} discrepancy, carrying the
 * recomputed and stored HMACs, and the walk carries on. So one edited entry is reported once and
 * not as a cascade, and nothing here ever throws because of tampered data. A stored HMAC that isn't
 * 32 bytes, which V1's {@code CHECK (octet_length(hmac) = 32)} should rule out, is read as 32 zero
 * bytes: it never matches a real HMAC, it fits the OpenAPI {@code actual} pattern, and it breaks
 * the next entry too, exactly like a replaced HMAC (ADR-0008 §4).
 *
 * <p>Holds no state between calls and never writes. The caller supplies the read-only REPEATABLE
 * READ snapshot (FR-5.1).
 */
public class HmacHashChainService implements HashChainService {

  private static final HexFormat HEX = HexFormat.of();

  private final ReconciliationQueries queries;
  private final EntryHasher hasher;

  public HmacHashChainService(ReconciliationQueries queries, EntryHasher hasher) {
    this.queries = queries;
    this.hasher = hasher;
  }

  @Override
  public List<Discrepancy> verify(UUID walletId) {
    Walker walker = new Walker();
    queries.chainEntries(walletId).forEach(walker::accept);
    return walker.broken;
  }

  @Override
  public List<Discrepancy> verifyAll() {
    Walker walker = new Walker();
    queries.forEachChainEntry(walker::accept);
    return walker.broken;
  }

  /**
   * Walks entries grouped by wallet and in {@code seq} order, restarting from the starting hash
   * whenever the wallet changes. Both {@code verify} methods share it, so they can't disagree.
   */
  private final class Walker {
    private final List<Discrepancy> broken = new ArrayList<>();
    private UUID wallet;
    private byte[] previous;
    private long expectedSeq;

    void accept(StoredChainEntry entry) {
      if (!entry.input().walletId().equals(wallet)) {
        wallet = entry.input().walletId();
        previous = EntryHasher.genesis();
        expectedSeq = 1;
      }
      byte[] stored = asStoredHash(entry.storedHmac());
      byte[] recomputed = hasher.hash(entry.input(), previous);
      boolean sequenceOk = entry.input().seq() == expectedSeq;
      boolean macOk = MessageDigest.isEqual(recomputed, stored);
      if (!sequenceOk || !macOk) {
        broken.add(
            Discrepancy.hashChainBroken(
                entry.input().entryId(), HEX.formatHex(recomputed), HEX.formatHex(stored)));
      }
      previous = stored;
      expectedSeq = entry.input().seq() + 1;
    }
  }

  /** The stored HMAC, or 32 zero bytes if it is missing or the wrong length. */
  private static byte[] asStoredHash(byte[] storedHmac) {
    return storedHmac != null && storedHmac.length == EntryHasher.HASH_LENGTH
        ? storedHmac
        : EntryHasher.genesis();
  }
}
