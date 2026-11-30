package com.ledgerwallet.repository;

import com.ledgerwallet.repository.IdempotencyRepository.IdempotencyRecord;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** PostgreSQL implementation of advisory locking and stored-response persistence (ADR-0007). */
@Repository
public class JdbcIdempotencyRepository implements IdempotencyRepository {

  private static final RowMapper<IdempotencyRecord> RECORD_MAPPER =
      (result, rowNumber) ->
          new IdempotencyRecord(
              result.getString("idempotency_key"),
              result.getBytes("request_fingerprint"),
              result.getInt("response_status"),
              result.getString("response_content_type"),
              result.getString("response_body"),
              result.getObject("created_at", OffsetDateTime.class).toInstant());

  private final JdbcClient jdbc;

  public JdbcIdempotencyRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean tryLock(String key) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("tryLock requires an active transaction");
    }
    Long lockId = advisoryLockId(key);
    Boolean acquired =
        jdbc.sql("SELECT pg_try_advisory_xact_lock(:lockId)")
            .param("lockId", lockId)
            .query(Boolean.class)
            .single();
    return Boolean.TRUE.equals(acquired);
  }

  @Override
  public Optional<IdempotencyRecord> findByKey(String key) {
    return jdbc.sql(
            "SELECT idempotency_key, request_fingerprint, response_status, "
                + "response_content_type, response_body, created_at "
                + "FROM idempotency_keys WHERE idempotency_key = :key")
        .param("key", key)
        .query(RECORD_MAPPER)
        .optional();
  }

  @Override
  public void insert(IdempotencyRecord record) {
    try {
      jdbc.sql(
              "INSERT INTO idempotency_keys "
                  + "(idempotency_key, request_fingerprint, response_status, "
                  + "response_content_type, response_body, created_at) "
                  + "VALUES (:key, :fingerprint, :status, :contentType, :body, :createdAt)")
          .param("key", record.key())
          .param("fingerprint", record.requestFingerprint())
          .param("status", record.responseStatus())
          .param("contentType", record.responseContentType())
          .param("body", record.responseBody())
          .param("createdAt", utc(record.createdAt()))
          .update();
    } catch (DuplicateKeyException exception) {
      throw new IdempotencyRecordAlreadyExistsException(exception);
    }
  }

  @Override
  public int deleteOlderThan(Instant cutoff) {
    return jdbc.sql("DELETE FROM idempotency_keys WHERE created_at < :cutoff")
        .param("cutoff", utc(cutoff))
        .update();
  }

  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  private static long advisoryLockId(String key) {
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
      return ByteBuffer.wrap(hash, 0, Long.BYTES).order(ByteOrder.BIG_ENDIAN).getLong();
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }
}
