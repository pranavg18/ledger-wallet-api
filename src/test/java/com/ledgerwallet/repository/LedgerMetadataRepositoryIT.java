package com.ledgerwallet.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.TestcontainersConfiguration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * {@code ledger_metadata} through the application's own connection as {@code ledger_app} (ADR-0008
 * §5, NFR-DB-1).
 *
 * <p>The database is shared with other ITs and rows here can never be deleted, so every test uses
 * its own row name and never touches {@code hmac_key_check}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
class LedgerMetadataRepositoryIT {

  private static final Instant AT = Instant.parse("2026-11-29T10:15:30.123456Z");

  @Autowired LedgerMetadataRepository metadata;
  @Autowired JdbcClient jdbc;

  /** ADR-0008 §5: a missing row reads as empty. */
  @Test
  void findsNothingForAnUnknownName() {
    assertThat(metadata.find("it-" + UUID.randomUUID())).isEmpty();
  }

  /** ADR-0008 §5: the first insert wins, and a second never overwrites it (append-only). */
  @Test
  void keepsTheFirstValueOfAName() {
    String name = "it-" + UUID.randomUUID();

    metadata.insertIfAbsent(name, new byte[] {1, 2, 3}, AT);
    metadata.insertIfAbsent(name, new byte[] {9, 9, 9}, AT.plusSeconds(1));

    assertThat(metadata.find(name)).hasValueSatisfying(v -> assertThat(v).containsExactly(1, 2, 3));
    assertThat(
            jdbc.sql("SELECT created_at = :at FROM ledger_metadata WHERE name = :name")
                .param("at", java.time.OffsetDateTime.ofInstant(AT, java.time.ZoneOffset.UTC))
                .param("name", name)
                .query(Boolean.class)
                .single())
        .isTrue();
  }

  /** ADR-0008 §5: once an entry exists, the ledger reports it has entries. */
  @Test
  void seesEntriesInTheLedger() {
    UUID user = UUID.randomUUID();
    UUID wallet = UUID.randomUUID();
    UUID tx = UUID.randomUUID();
    jdbc.sql("INSERT INTO users (id, name, email, created_at) VALUES (:id, 'Meta', :email, now())")
        .param("id", user)
        .param("email", user + "@example.test")
        .update();
    jdbc.sql(
            "INSERT INTO wallets (id, user_id, currency, created_at)"
                + " VALUES (:id, :user, 'YMD', now())")
        .param("id", wallet)
        .param("user", user)
        .update();
    jdbc.sql(
            "INSERT INTO ledger_transactions (id, type, idempotency_key, created_at)"
                + " VALUES (:id, 'DEPOSIT', :key, now())")
        .param("id", tx)
        .param("key", "meta-" + tx)
        .update();
    jdbc.sql(
            "INSERT INTO ledger_entries (id, transaction_id, wallet_id, currency, amount_minor, seq,"
                + " hmac) VALUES (:id, :tx, :wallet, 'YMD', 1, 1, :hmac)")
        .param("id", UUID.randomUUID())
        .param("tx", tx)
        .param("wallet", wallet)
        .param("hmac", new byte[32])
        .update();

    assertThat(metadata.ledgerHasEntries()).isTrue();
  }
}
