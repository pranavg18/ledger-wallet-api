package com.ledgerwallet.repository;

import java.time.Instant;
import java.util.Optional;

/**
 * Persists idempotency responses and takes the non-blocking transaction-level key lock (FR-2.2 to
 * FR-2.7, NFR-REL-1, NFR-REL-2; ADR-0007).
 *
 * <p>The PostgreSQL provider uses {@code pg_try_advisory_xact_lock} with the signed bigint formed
 * from the first eight SHA-256 bytes of the key. The lock is released automatically at transaction
 * completion and returns immediately when another request holds it (FR-2.5). Records store the
 * exact response text, not JSONB, so a replay preserves the original body (FR-2.3).
 */
public interface IdempotencyRepository {

  /**
   * Attempts to take the key's transaction-level advisory lock without waiting.
   *
   * <p>Must be called inside an active database transaction. In autocommit mode PostgreSQL releases
   * the transaction-level lock at the end of this statement, so it cannot protect the operation.
   * Implementations must reject calls made without an active transaction.
   *
   * @param key the validated global idempotency key (FR-2.2)
   * @return {@code true} if this transaction owns the lock; {@code false} if another request holds
   *     it (FR-2.5)
   */
  boolean tryLock(String key);

  /** Returns the stored request and response for {@code key}, if one exists (FR-2.3, FR-2.4). */
  Optional<IdempotencyRecord> findByKey(String key);

  /** Inserts one completed cacheable response; the record and ledger write share a transaction. */
  void insert(IdempotencyRecord record);

  /** Deletes records older than {@code cutoff}; the caller derives the cutoff from its Clock. */
  int deleteOlderThan(Instant cutoff);

  /**
   * One persisted idempotency outcome, matching the ADR-0007 table.
   *
   * <p>The fingerprint is copied on construction and access. Equality and hashing compare its
   * contents, as they do for the other record components.
   */
  record IdempotencyRecord(
      String key,
      byte[] requestFingerprint,
      int responseStatus,
      String responseContentType,
      String responseBody,
      Instant createdAt) {

    public IdempotencyRecord {
      requestFingerprint = requestFingerprint.clone();
    }

    @Override
    public byte[] requestFingerprint() {
      return requestFingerprint.clone();
    }

    @Override
    public boolean equals(Object other) {
      if (this == other) {
        return true;
      }
      if (!(other instanceof IdempotencyRecord record)) {
        return false;
      }
      return responseStatus == record.responseStatus
          && key.equals(record.key)
          && java.util.Arrays.equals(requestFingerprint, record.requestFingerprint)
          && responseContentType.equals(record.responseContentType)
          && responseBody.equals(record.responseBody)
          && createdAt.equals(record.createdAt);
    }

    @Override
    public int hashCode() {
      int result = key.hashCode();
      result = 31 * result + java.util.Arrays.hashCode(requestFingerprint);
      result = 31 * result + responseStatus;
      result = 31 * result + responseContentType.hashCode();
      result = 31 * result + responseBody.hashCode();
      result = 31 * result + createdAt.hashCode();
      return result;
    }

    @Override
    public String toString() {
      return "IdempotencyRecord[key="
          + key
          + ", requestFingerprint="
          + requestFingerprint.length
          + " bytes, responseStatus="
          + responseStatus
          + ", responseContentType="
          + responseContentType
          + ", responseBodyLength="
          + responseBody.length()
          + ", createdAt="
          + createdAt
          + "]";
    }
  }
}
