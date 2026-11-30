package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.EntryHashInput;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.e2e.E2eTestBase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * An owner's edit of one entry, caught over HTTP as every kind of discrepancy (FR-5.2 to FR-5.5,
 * FR-4.1, FR-4.6). The user guide's "What a discrepancy looks like" reports these findings, so that
 * nobody has to edit a local or demo ledger to see them.
 *
 * <p>It builds one genuine deposit, with chained HMACs from the application's own hasher and
 * correct cached balances. Then, as {@code ledger_owner}, it tries to edit an entry, and when the
 * trigger stops that, switches the trigger off, adds 100 to the entry and switches it back on. One
 * edited row must show up as all four kinds of discrepancy.
 *
 * <p>Gets its own context and fresh database (the property below appears nowhere else). The tests
 * run in order, because the edit can never be undone.
 */
@TestPropertySource(
    properties = {
      "ledger.admin-token=" + ReconciliationTamperDetectionIT.TOKEN,
      "ledger.test-database=reconciliation-tamper-detection-only"
    })
@TestMethodOrder(OrderAnnotation.class)
class ReconciliationTamperDetectionIT extends E2eTestBase {

  static final String TOKEN = "it-tamper-token-not-a-secret";
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Instant AT = Instant.parse("2026-11-30T09:00:00.123456Z");
  private static final long DEPOSIT = 10_000;

  /** The owner's edit: trigger off, add 100 to one entry, trigger back on. */
  private static final List<String> OWNER_TAMPERING =
      List.of(
          "ALTER TABLE ledger_entries DISABLE TRIGGER ledger_entries_reject_update_delete",
          "UPDATE ledger_entries SET amount_minor = amount_minor + 100 WHERE id = '%s'",
          "ALTER TABLE ledger_entries ENABLE ALWAYS TRIGGER ledger_entries_reject_update_delete");

  /** IDs of the genuine deposit, shared between the ordered tests. */
  private static UUID transaction;

  private static UUID userWallet;
  private static UUID userEntry;
  private static byte[] userEntryHmac;

  @Autowired JdbcClient jdbc;
  @Autowired EntryHasher hasher;
  @Autowired PostgreSQLContainer postgres;

  /** FR-5.6: a genuine deposit, chained with the application's key, reconciles as BALANCED. */
  @Test
  @Order(1)
  void aGenuineDepositIsBalanced() {
    postGenuineDeposit();

    JsonNode report = reconcile();

    assertThat(report.get("status").asString()).isEqualTo("BALANCED");
    assertThat(report.get("discrepancies")).isEmpty();
    assertThat(report.get("counts").get("entries").asLong()).isEqualTo(2);
  }

  /** FR-4.1: the owner can't edit an entry while the trigger is on, so nothing changes. */
  @Test
  @Order(2)
  void theTriggerStopsADirectEdit() {
    assertThatThrownBy(() -> asOwner(List.of(OWNER_TAMPERING.get(1))))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining("ledger table ledger_entries is append-only: UPDATE rejected");

    assertThat(reconcile().get("status").asString()).isEqualTo("BALANCED");
  }

  /**
   * FR-5.2 to FR-5.5: with the trigger switched off, one edited amount is reported as a currency
   * that no longer sums to zero, an unbalanced transaction, a cached balance that no longer matches
   * its entries, and a broken hash chain at that entry, in that order.
   */
  @Test
  @Order(3)
  void oneEditedEntryShowsAsEveryKindOfDiscrepancy() throws SQLException {
    asOwner(OWNER_TAMPERING);

    JsonNode report = reconcile();

    assertThat(report.get("status").asString()).isEqualTo("DISCREPANCY");
    JsonNode found = report.get("discrepancies");
    assertThat(found).hasSize(4);
    assertThat(found.get(0).toString())
        .isEqualTo(
            "{\"type\":\"CURRENCY_NOT_ZERO\",\"id\":\"INR\",\"expectedMinor\":0,\"actualMinor\":100}");
    assertThat(found.get(1).toString())
        .isEqualTo(
            "{\"type\":\"UNBALANCED_TRANSACTION\",\"id\":\""
                + transaction
                + "\",\"expectedMinor\":0,\"actualMinor\":100}");
    assertThat(found.get(2).toString())
        .isEqualTo(
            "{\"type\":\"BALANCE_MISMATCH\",\"id\":\""
                + userWallet
                + "\",\"expectedMinor\":10100,\"actualMinor\":10000}");
    JsonNode chain = found.get(3);
    assertThat(chain.get("type").asString()).isEqualTo("HASH_CHAIN_BROKEN");
    assertThat(chain.get("id").asString()).isEqualTo(userEntry.toString());
    assertThat(chain.get("actual").asString()).isEqualTo(HexFormat.of().formatHex(userEntryHmac));
    assertThat(chain.get("expected").asString())
        .matches("[0-9a-f]{64}")
        .isNotEqualTo(chain.get("actual").asString());
  }

  // --- helpers -----------------------------------------------------------------------------

  private JsonNode reconcile() {
    String body =
        http.get()
            .uri(ReconciliationController.PATH)
            .header(AdminTokenFilter.HEADER, TOKEN)
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(String.class)
            .returnResult()
            .getResponseBody();
    assertThat(body).isNotNull();
    return JSON.readTree(body);
  }

  /** Runs {@code statements} in one transaction as {@code ledger_owner}. */
  private void asOwner(List<String> statements) throws SQLException {
    try (Connection owner =
        DriverManager.getConnection(
            postgres.getJdbcUrl(),
            TestcontainersConfiguration.OWNER_ROLE,
            TestcontainersConfiguration.OWNER_ROLE)) {
      owner.setAutoCommit(false);
      try (Statement s = owner.createStatement()) {
        for (String sql : statements) {
          s.execute(sql.formatted(userEntry));
        }
        owner.commit();
      } catch (SQLException e) {
        owner.rollback();
        throw e;
      }
    }
  }

  /** A deposit of 10,000 from the INR system account, hashed and balanced as the engine would. */
  private void postGenuineDeposit() {
    UUID system = inrSystemAccount();
    UUID user = UUID.randomUUID();
    jdbc.sql("INSERT INTO users (id, name, email, created_at) VALUES (:id, 'Demo', :email, now())")
        .param("id", user)
        .param("email", user + "@example.test")
        .update();
    userWallet = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO wallets (id, user_id, currency, balance_minor, created_at)"
                + " VALUES (:id, :userId, 'INR', :balance, now())")
        .param("id", userWallet)
        .param("userId", user, Types.OTHER)
        .param("balance", DEPOSIT)
        .update();
    jdbc.sql("UPDATE wallets SET balance_minor = balance_minor - :amount WHERE id = :id")
        .param("amount", DEPOSIT)
        .param("id", system)
        .update();

    transaction = UUID.randomUUID();
    String key = "tamper-demo-" + transaction;
    jdbc.sql(
            "INSERT INTO ledger_transactions (id, type, idempotency_key, created_at)"
                + " VALUES (:id, 'DEPOSIT', :key, :at)")
        .param("id", transaction)
        .param("key", key)
        .param("at", OffsetDateTime.ofInstant(AT, ZoneOffset.UTC))
        .update();
    entry(system, -DEPOSIT, key);
    userEntry = UUID.randomUUID();
    userEntryHmac = entry(userWallet, DEPOSIT, key, userEntry);
  }

  private void entry(UUID wallet, long amount, String key) {
    entry(wallet, amount, key, UUID.randomUUID());
  }

  /** Appends one entry to {@code wallet}'s chain, after its current head. */
  private byte[] entry(UUID wallet, long amount, String key, UUID id) {
    long seq =
        jdbc.sql("SELECT COALESCE(MAX(seq), 0) FROM ledger_entries WHERE wallet_id = :wallet")
            .param("wallet", wallet)
            .query(Long.class)
            .single();
    byte[] previous =
        seq == 0
            ? EntryHasher.genesis()
            : jdbc.sql("SELECT hmac FROM ledger_entries WHERE wallet_id = :wallet AND seq = :seq")
                .param("wallet", wallet)
                .param("seq", seq)
                .query(byte[].class)
                .single();
    EntryHashInput input =
        new EntryHashInput(
            id, wallet, seq + 1, "INR", amount, transaction, "DEPOSIT", AT, key, null, null);
    byte[] hmac = hasher.hash(input, previous);
    jdbc.sql(
            "INSERT INTO ledger_entries (id, transaction_id, wallet_id, currency, amount_minor,"
                + " seq, hmac) VALUES (:id, :tx, :wallet, 'INR', :amount, :seq, :hmac)")
        .param("id", id)
        .param("tx", transaction)
        .param("wallet", wallet)
        .param("amount", amount)
        .param("seq", seq + 1)
        .param("hmac", hmac)
        .update();
    return hmac;
  }

  /**
   * The INR system account: the one created at startup if there is one (FR-1.7), or a new one on a
   * schema that doesn't create it yet.
   */
  private UUID inrSystemAccount() {
    return jdbc.sql("SELECT id FROM wallets WHERE user_id IS NULL AND currency = 'INR'")
        .query(UUID.class)
        .optional()
        .orElseGet(() -> {
          UUID id = UUID.randomUUID();
          jdbc.sql(
                  "INSERT INTO wallets (id, user_id, currency, balance_minor, created_at)"
                      + " VALUES (:id, NULL, 'INR', 0, now())")
              .param("id", id)
              .update();
          return id;
        });
  }
}
