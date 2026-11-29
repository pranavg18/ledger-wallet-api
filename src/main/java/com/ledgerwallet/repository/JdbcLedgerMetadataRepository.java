package com.ledgerwallet.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code ledger_metadata} over V1, with {@code JdbcClient} and bound parameters (ADR-0009, ADR-0008
 * §5).
 *
 * <p>{@code ledger_app} may only {@code SELECT} and {@code INSERT} here, and the append-only
 * triggers reject every {@code UPDATE}, {@code DELETE} and {@code TRUNCATE}. So a stored key check
 * can never be overwritten: a mismatch can only stop the application.
 */
@Repository
public class JdbcLedgerMetadataRepository implements LedgerMetadataRepository {

  private final JdbcClient jdbc;

  public JdbcLedgerMetadataRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<byte[]> find(String name) {
    return jdbc.sql("SELECT value FROM ledger_metadata WHERE name = :name")
        .param("name", name)
        .query((rs, row) -> rs.getBytes("value"))
        .optional();
  }

  @Override
  public void insertIfAbsent(String name, byte[] value, Instant createdAt) {
    jdbc.sql(
            """
            INSERT INTO ledger_metadata (name, value, created_at)
            VALUES (:name, :value, :createdAt)
            ON CONFLICT (name) DO NOTHING
            """)
        .param("name", name)
        .param("value", value)
        .param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
        .update();
  }

  @Override
  public boolean ledgerHasEntries() {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM ledger_entries)").query(Boolean.class).single();
  }
}
