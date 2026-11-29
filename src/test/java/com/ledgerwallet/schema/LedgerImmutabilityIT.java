package com.ledgerwallet.schema;

import static com.ledgerwallet.schema.SchemaTestSupport.INSUFFICIENT_PRIVILEGE;
import static com.ledgerwallet.schema.SchemaTestSupport.RAISE_EXCEPTION;
import static com.ledgerwallet.schema.SchemaTestSupport.assertFails;
import static com.ledgerwallet.schema.SchemaTestSupport.insertEntry;
import static com.ledgerwallet.schema.SchemaTestSupport.insertTransfer;
import static com.ledgerwallet.schema.SchemaTestSupport.insertUser;
import static com.ledgerwallet.schema.SchemaTestSupport.insertWallet;
import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.TestcontainersConfiguration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * FR-4.1 and NFR-INT-3: the ledger tables reject every {@code UPDATE}, {@code DELETE} and {@code
 * TRUNCATE}, and the application's role can't switch that protection off (ADR-0008 §1, §2).
 *
 * <p>Two connections: {@code app} is the application's own, as {@code ledger_app}; {@code owner}
 * connects as {@code ledger_owner}, which owns the tables, to show the triggers stop even the
 * owner.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
class LedgerImmutabilityIT {

  private static final List<String> APPEND_ONLY_TABLES =
      List.of("ledger_transactions", "ledger_entries", "ledger_metadata");

  @Autowired JdbcClient app;

  @Autowired Environment environment;

  private JdbcClient owner;

  @BeforeEach
  void connectAsOwner() {
    owner =
        JdbcClient.create(
            new DriverManagerDataSource(
                environment.getRequiredProperty("spring.flyway.url"),
                environment.getRequiredProperty("spring.flyway.user"),
                environment.getRequiredProperty("spring.flyway.password")));
    // Some rows to protect, so a broken trigger would visibly change data.
    UUID wallet = insertWallet(app, insertUser(app), "INR");
    insertEntry(app, insertTransfer(app), wallet, "INR", 100, 1);
  }

  /** FR-4.1: the application connects as ledger_app, which owns no table. */
  @Test
  void applicationConnectsAsNonOwner() {
    assertThat(app.sql("SELECT current_user").query(String.class).single())
        .isEqualTo(TestcontainersConfiguration.APP_ROLE);
    assertThat(
            app.sql("SELECT count(*) FROM pg_tables WHERE tableowner = current_user")
                .query(Long.class)
                .single())
        .isZero();
  }

  /** FR-4.1: ledger_app has no UPDATE, DELETE or TRUNCATE on the append-only tables. */
  @ParameterizedTest
  @ValueSource(strings = {"ledger_transactions", "ledger_entries", "ledger_metadata"})
  void applicationCannotChangeAppendOnlyTables(String table) {
    String column = table.equals("ledger_metadata") ? "name" : "id";

    assertFails(
        () -> app.sql("UPDATE " + table + " SET " + column + " = " + column).update(),
        INSUFFICIENT_PRIVILEGE);
    assertFails(() -> app.sql("DELETE FROM " + table).update(), INSUFFICIENT_PRIVILEGE);
    assertFails(() -> app.sql("TRUNCATE " + table).update(), INSUFFICIENT_PRIVILEGE);
  }

  /** FR-4.1, NFR-INT-3: the triggers reject UPDATE and DELETE even for the owner. */
  @ParameterizedTest
  @ValueSource(strings = {"ledger_transactions", "ledger_entries", "ledger_metadata"})
  void triggersRejectUpdateAndDeleteForOwner(String table) {
    String column = table.equals("ledger_metadata") ? "name" : "id";

    assertFails(
        () -> owner.sql("UPDATE " + table + " SET " + column + " = " + column).update(),
        RAISE_EXCEPTION);
    assertFails(() -> owner.sql("DELETE FROM " + table).update(), RAISE_EXCEPTION);
  }

  /** FR-4.1: statement-level triggers reject a statement even when it matches no rows. */
  @ParameterizedTest
  @ValueSource(strings = {"ledger_transactions", "ledger_entries", "ledger_metadata"})
  void triggersRejectStatementsMatchingNoRows(String table) {
    assertFails(() -> owner.sql("DELETE FROM " + table + " WHERE false").update(), RAISE_EXCEPTION);
  }

  /**
   * FR-4.1: TRUNCATE is rejected for the owner too. {@code ledger_transactions} is truncated
   * together with {@code ledger_entries}, because truncating it alone already fails on the foreign
   * key from entries before any trigger runs.
   */
  @Test
  void triggersRejectTruncateForOwner() {
    assertFails(() -> owner.sql("TRUNCATE ledger_entries").update(), RAISE_EXCEPTION);
    assertFails(
        () -> owner.sql("TRUNCATE ledger_entries, ledger_transactions").update(), RAISE_EXCEPTION);
    assertFails(() -> owner.sql("TRUNCATE ledger_metadata").update(), RAISE_EXCEPTION);
  }

  /** FR-4.1: only the owner may disable a trigger, so ledger_app can't switch them off. */
  @ParameterizedTest
  @ValueSource(strings = {"ledger_transactions", "ledger_entries", "ledger_metadata"})
  void applicationCannotDisableTriggers(String table) {
    assertFails(
        () -> app.sql("ALTER TABLE " + table + " DISABLE TRIGGER ALL").update(),
        INSUFFICIENT_PRIVILEGE);
  }

  /** FR-4.1: ledger_app can't enter replica mode, the other way around ordinary triggers. */
  @Test
  void applicationCannotSetReplicationRole() {
    assertFails(
        () -> app.sql("SET session_replication_role = replica").update(), INSUFFICIENT_PRIVILEGE);
  }

  /** ADR-0008 §1: every append-only trigger is ENABLE ALWAYS, so it fires in replica mode too. */
  @Test
  void triggersAreEnabledAlways() {
    List<String> states =
        owner
            .sql(
                "SELECT t.tgenabled::text FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid"
                    + " WHERE NOT t.tgisinternal AND c.relname IN (:tables)")
            .param("tables", APPEND_ONLY_TABLES)
            .query(String.class)
            .list();

    assertThat(states).hasSize(6).containsOnly("A");
  }

  /** NFR-INT-4: ledger_app may update the cached balance, and no other wallet column. */
  @Test
  void applicationMayUpdateOnlyTheCachedBalance() {
    UUID wallet = insertWallet(app, insertUser(app), "INR");

    app.sql("UPDATE wallets SET balance_minor = 250 WHERE id = :id").param("id", wallet).update();
    assertFails(
        () ->
            app.sql("UPDATE wallets SET currency = 'USD' WHERE id = :id")
                .param("id", wallet)
                .update(),
        INSUFFICIENT_PRIVILEGE);
  }

  /** FR-2.7, ADR-0007 §4: ledger_app may purge idempotency records but never update them. */
  @Test
  void applicationMayDeleteButNotUpdateIdempotencyRecords() {
    String key = UUID.randomUUID().toString();
    app.sql(
            "INSERT INTO idempotency_keys (idempotency_key, request_fingerprint, response_status,"
                + " response_content_type, response_body, created_at)"
                + " VALUES (:key, :fingerprint, 201, 'application/json', '{}', now())")
        .param("key", key)
        .param("fingerprint", new byte[32])
        .update();

    assertFails(
        () ->
            app.sql(
                    "UPDATE idempotency_keys SET response_status = 404 WHERE idempotency_key = :key")
                .param("key", key)
                .update(),
        INSUFFICIENT_PRIVILEGE);
    assertThat(
            app.sql("DELETE FROM idempotency_keys WHERE idempotency_key = :key")
                .param("key", key)
                .update())
        .isEqualTo(1);
  }

  /** ADR-0008 §2: ledger_app has no access to Flyway's history table. */
  @Test
  void applicationCannotReadMigrationHistory() {
    assertFails(
        () -> app.sql("SELECT count(*) FROM flyway_schema_history").query(Long.class).single(),
        INSUFFICIENT_PRIVILEGE);
  }
}
