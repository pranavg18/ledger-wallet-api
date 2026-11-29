package com.ledgerwallet.service;

import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.LedgerMetadataRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Optional;

/**
 * The FR-4.6 startup check: the service refuses to start if {@code LEDGER_HMAC_KEY} differs from
 * the key the ledger was created with (ADR-0008 §5).
 *
 * <p>The stored value is {@code HMAC-SHA-256(key, "ledger-wallet-api/hmac-key-check/v1")} in the
 * {@code hmac_key_check} row of {@code ledger_metadata}:
 *
 * <ol>
 *   <li><b>Row missing, ledger empty:</b> a new ledger. The value is inserted ({@code ON CONFLICT
 *       DO NOTHING}) and then read back and compared, so if two instances start at once, both agree
 *       on whichever insert won.
 *   <li><b>Row missing, entries exist:</b> read the row again first. Another instance starting at
 *       the same time may have stored its check and posted the first entry since the first read,
 *       and it always commits the check before any entry, so a fresh read sees it. Then compare as
 *       below. If the row is still missing, the key the ledger was created with is unknown, so it
 *       can't be checked. Refuse to start.
 *   <li><b>Row present:</b> compare with {@link MessageDigest#isEqual}. A different value means a
 *       different key. Refuse to start.
 * </ol>
 *
 * <p>Run it outside any transaction, so each query is its own READ COMMITTED statement and sees
 * every commit made before it starts. Inside one REPEATABLE READ transaction, the second read would
 * see the same snapshot as the first and the race above would come back.
 *
 * <p>Errors name the cause and never a key or a hash value (NFR-SEC-3). The row can never be
 * overwritten (append-only, {@code SELECT, INSERT} only), so a mismatch is never "fixed" by
 * writing.
 */
public class HmacKeyVerifier {

  /** The fixed string of ADR-0008 §5. Must never change once a ledger exists (FR-4.6). */
  static final byte[] KEY_CHECK_MESSAGE =
      "ledger-wallet-api/hmac-key-check/v1".getBytes(StandardCharsets.US_ASCII);

  private final LedgerMetadataRepository metadata;
  private final HmacSha256EntryHasher hasher;

  public HmacKeyVerifier(LedgerMetadataRepository metadata, HmacSha256EntryHasher hasher) {
    this.metadata = metadata;
    this.hasher = hasher;
  }

  /**
   * Runs the check once.
   *
   * @param now the time to record if this is a new ledger, from {@code Clock}, truncated to
   *     microseconds
   * @throws IllegalStateException if the key doesn't match the ledger, or the ledger has entries
   *     but no key check
   */
  public void verify(Instant now) {
    byte[] expected = hasher.mac(KEY_CHECK_MESSAGE);
    Optional<byte[]> stored = metadata.find(LedgerMetadataRepository.HMAC_KEY_CHECK);
    if (stored.isEmpty()) {
      if (metadata.ledgerHasEntries()) {
        // Another instance may have stored its key check and posted the first entry since the
        // read above. It commits the check before any entry, so a fresh read now sees it (#105).
        stored = metadata.find(LedgerMetadataRepository.HMAC_KEY_CHECK);
        if (stored.isEmpty()) {
          throw new IllegalStateException(
              "ledger_metadata has no hmac_key_check but the ledger has entries, so"
                  + " LEDGER_HMAC_KEY can't be checked against the key the ledger was created with"
                  + " (FR-4.6)");
        }
      } else {
        metadata.insertIfAbsent(LedgerMetadataRepository.HMAC_KEY_CHECK, expected, now);
        stored = metadata.find(LedgerMetadataRepository.HMAC_KEY_CHECK);
      }
    }
    if (stored.isEmpty() || !MessageDigest.isEqual(stored.get(), expected)) {
      throw new IllegalStateException(
          "LEDGER_HMAC_KEY is not the key this ledger was created with; refusing to start (FR-4.6)");
    }
  }
}
