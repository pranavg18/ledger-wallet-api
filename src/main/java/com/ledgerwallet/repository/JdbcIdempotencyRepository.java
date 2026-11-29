package com.ledgerwallet.repository;

import com.ledgerwallet.repository.IdempotencyRepository.IdempotencyRecord;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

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
              result.getTimestamp("created_at").toInstant());

  private final JdbcTemplate jdbc;

  public JdbcIdempotencyRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean tryLock(String key) {
    Long lockId = advisoryLockId(key);
    Boolean acquired =
        jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, lockId);
    return Boolean.TRUE.equals(acquired);
  }

  @Override
  public Optional<IdempotencyRecord> findByKey(String key) {
    List<IdempotencyRecord> rows =
        jdbc.query(
            "SELECT idempotency_key, request_fingerprint, response_status, "
                + "response_content_type, response_body, created_at "
                + "FROM idempotency_keys WHERE idempotency_key = ?",
            RECORD_MAPPER,
            key);
    return rows.stream().findFirst();
  }

  @Override
  public void insert(IdempotencyRecord record) {
    try {
      jdbc.update(
          "INSERT INTO idempotency_keys "
              + "(idempotency_key, request_fingerprint, response_status, "
              + "response_content_type, response_body, created_at) VALUES (?, ?, ?, ?, ?, ?)",
          record.key(),
          record.requestFingerprint(),
          record.responseStatus(),
          record.responseContentType(),
          record.responseBody(),
          Timestamp.from(record.createdAt()));
    } catch (DuplicateKeyException exception) {
      throw new IdempotencyRecordAlreadyExistsException(exception);
    }
  }

  @Override
  public int deleteOlderThan(Instant cutoff) {
    return jdbc.update("DELETE FROM idempotency_keys WHERE created_at < ?", Timestamp.from(cutoff));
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
