package com.ledgerwallet.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Types;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.postgresql.util.PSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Row builders and assertions shared by the V1 schema integration tests. */
final class SchemaTestSupport {

  /** SQLSTATE for a unique violation. */
  static final String UNIQUE_VIOLATION = "23505";

  /** SQLSTATE for a foreign-key violation. */
  static final String FOREIGN_KEY_VIOLATION = "23503";

  /** SQLSTATE for a CHECK violation. */
  static final String CHECK_VIOLATION = "23514";

  /** SQLSTATE for a missing privilege. */
  static final String INSUFFICIENT_PRIVILEGE = "42501";

  /** SQLSTATE of {@code RAISE EXCEPTION}, used by the append-only triggers. */
  static final String RAISE_EXCEPTION = "P0001";

  private static final AtomicInteger CURRENCY_SEQUENCE = new AtomicInteger();

  private SchemaTestSupport() {}

  /**
   * Returns a currency code no other test uses, for tests that create system accounts. Codes start
   * with {@code Q} so they never clash with the supported INR, USD and EUR accounts.
   */
  static String uniqueCurrency() {
    int n = CURRENCY_SEQUENCE.getAndIncrement();
    return "Q" + (char) ('A' + (n / 26) % 26) + (char) ('A' + n % 26);
  }

  static UUID insertUser(JdbcClient jdbc, String email) {
    UUID id = UUID.randomUUID();
    jdbc.sql("INSERT INTO users (id, name, email, created_at) VALUES (:id, 'Test', :email, now())")
        .param("id", id)
        .param("email", email)
        .update();
    return id;
  }

  static UUID insertUser(JdbcClient jdbc) {
    return insertUser(jdbc, UUID.randomUUID() + "@example.test");
  }

  /** Inserts a wallet; {@code userId} null makes it a system funding account. */
  static UUID insertWallet(JdbcClient jdbc, UUID userId, String currency) {
    UUID id = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO wallets (id, user_id, currency, created_at)"
                + " VALUES (:id, :userId, :currency, now())")
        .param("id", id)
        .param("userId", userId, Types.OTHER)
        .param("currency", currency)
        .update();
    return id;
  }

  static UUID insertTransaction(JdbcClient jdbc, String type, UUID reversesTransactionId) {
    UUID id = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO ledger_transactions"
                + " (id, type, idempotency_key, reverses_transaction_id, created_at)"
                + " VALUES (:id, :type, :key, :reverses, now())")
        .param("id", id)
        .param("type", type)
        .param("key", UUID.randomUUID().toString())
        .param("reverses", reversesTransactionId, Types.OTHER)
        .update();
    return id;
  }

  static UUID insertTransfer(JdbcClient jdbc) {
    return insertTransaction(jdbc, "TRANSFER", null);
  }

  static UUID insertEntry(
      JdbcClient jdbc, UUID transactionId, UUID walletId, String currency, long amount, long seq) {
    return insertEntry(jdbc, transactionId, walletId, currency, amount, seq, new byte[32]);
  }

  static UUID insertEntry(
      JdbcClient jdbc,
      UUID transactionId,
      UUID walletId,
      String currency,
      long amount,
      long seq,
      byte[] hmac) {
    UUID id = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO ledger_entries"
                + " (id, transaction_id, wallet_id, currency, amount_minor, seq, hmac)"
                + " VALUES (:id, :tx, :wallet, :currency, :amount, :seq, :hmac)")
        .param("id", id)
        .param("tx", transactionId)
        .param("wallet", walletId)
        .param("currency", currency)
        .param("amount", amount)
        .param("seq", seq)
        .param("hmac", hmac)
        .update();
    return id;
  }

  /** Asserts the statement fails with this SQLSTATE and, for constraint errors, this name. */
  static void assertFails(ThrowingCallable statement, String sqlState, String constraint) {
    assertThatThrownBy(statement)
        .satisfies(e -> {
          PSQLException psql = rootPsqlException(e);
          assertThat(psql.getSQLState())
              .as("SQLSTATE of: %s", psql.getMessage())
              .isEqualTo(sqlState);
          if (constraint != null) {
            assertThat(psql.getServerErrorMessage()).isNotNull();
            assertThat(psql.getServerErrorMessage().getConstraint()).isEqualTo(constraint);
          }
        });
  }

  /** Asserts the statement fails with this SQLSTATE. */
  static void assertFails(ThrowingCallable statement, String sqlState) {
    assertFails(statement, sqlState, null);
  }

  private static PSQLException rootPsqlException(Throwable thrown) {
    for (Throwable t = thrown; t != null; t = t.getCause()) {
      if (t instanceof PSQLException psql) {
        return psql;
      }
    }
    throw new AssertionError("Expected a PostgreSQL error, got " + thrown, thrown);
  }
}
