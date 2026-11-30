package com.ledgerwallet.repository;

import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.LedgerTransaction;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Access to {@code ledger_transactions} and {@code ledger_entries} (FR-4, NFR-DB-1).
 *
 * <p>Both tables are append-only: there is no update or delete here, and the database rejects them
 * anyway (FR-4.1, ADR-0008 §1).
 */
public interface LedgerRepository {

  /**
   * The newest entry of a wallet's chain: where the next entry continues from (ADR-0005 §3).
   *
   * @param seq the highest {@code seq} of the wallet
   * @param hmac that entry's stored HMAC, {@value EntryHasher#HASH_LENGTH} bytes; copied in and out
   */
  record ChainHead(long seq, byte[] hmac) {

    public ChainHead {
      Objects.requireNonNull(hmac, "hmac");
      if (seq < 1) {
        throw new IllegalArgumentException("seq must be at least 1");
      }
      if (hmac.length != EntryHasher.HASH_LENGTH) {
        throw new IllegalArgumentException("hmac must be " + EntryHasher.HASH_LENGTH + " bytes");
      }
      hmac = hmac.clone();
    }

    @Override
    public byte[] hmac() {
      return hmac.clone();
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof ChainHead h && seq == h.seq && Arrays.equals(hmac, h.hmac);
    }

    @Override
    public int hashCode() {
      return 31 * Long.hashCode(seq) + Arrays.hashCode(hmac);
    }
  }

  /**
   * One line of a wallet statement (FR-1.5).
   *
   * @param entry the entry
   * @param createdAt its transaction's time, which the API shows as the entry's
   */
  record StatementEntry(Entry entry, Instant createdAt) {

    public StatementEntry {
      Objects.requireNonNull(entry, "entry");
      Objects.requireNonNull(createdAt, "createdAt");
    }
  }

  /**
   * Inserts the transaction row, then its entries, in the caller's transaction.
   *
   * @throws com.ledgerwallet.domain.DomainException {@code ALREADY_REVERSED} when {@code
   *     ledger_transactions_reverses_key} rejects a second reversal. The posting engine checks
   *     first under the lock, so this is only the FR-4.3 backstop (ADR-0006 §3 step 5)
   */
  void insert(LedgerTransaction transaction);

  /**
   * Returns the wallet's entry with the highest {@code seq}, or empty if it has none, in which case
   * the next entry gets {@code seq} 1 and chains to {@code EntryHasher.genesis()} (ADR-0005 §3,
   * ADR-0008 §3). Only meaningful under the wallet lock, at READ COMMITTED (ADR-0006 §1).
   */
  Optional<ChainHead> findChainHead(UUID walletId);

  /**
   * Returns the ID of the reversal of {@code transactionId}, if one exists (FR-4.3). The posting
   * engine calls this under the wallet lock, so a reversal another request committed first is seen.
   */
  Optional<UUID> findReversalOf(UUID transactionId);

  /**
   * Returns the transaction with all its entries, if it exists (FR-4.7, FR-4.2). The table keeps no
   * posting order, so entries come back debits first, then by ID.
   */
  Optional<LedgerTransaction> findTransaction(UUID id);

  /**
   * Returns one page of a wallet's statement, newest first (FR-1.5, ADR-0005 §4):
   *
   * <pre>{@code
   * WHERE wallet_id = :walletId AND seq < :beforeSeq ORDER BY seq DESC LIMIT :limit
   * }</pre>
   *
   * @param beforeSeq the cursor: the last {@code seq} of the previous page, or {@link
   *     Long#MAX_VALUE} for the first page
   * @param limit 1 to 200, checked by the API
   */
  List<StatementEntry> findStatementPage(UUID walletId, long beforeSeq, int limit);
}
