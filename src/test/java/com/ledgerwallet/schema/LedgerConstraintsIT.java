package com.ledgerwallet.schema;

import static com.ledgerwallet.schema.SchemaTestSupport.CHECK_VIOLATION;
import static com.ledgerwallet.schema.SchemaTestSupport.FOREIGN_KEY_VIOLATION;
import static com.ledgerwallet.schema.SchemaTestSupport.UNIQUE_VIOLATION;
import static com.ledgerwallet.schema.SchemaTestSupport.assertFails;
import static com.ledgerwallet.schema.SchemaTestSupport.insertEntry;
import static com.ledgerwallet.schema.SchemaTestSupport.insertTransaction;
import static com.ledgerwallet.schema.SchemaTestSupport.insertTransfer;
import static com.ledgerwallet.schema.SchemaTestSupport.insertUser;
import static com.ledgerwallet.schema.SchemaTestSupport.insertWallet;
import static com.ledgerwallet.schema.SchemaTestSupport.uniqueCurrency;
import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.TestcontainersConfiguration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * One test per NFR-DB-2 constraint and per extra CHECK in {@code V1}, run through the application's
 * own connection as {@code ledger_app} (NFR-DB-1, NFR-DB-2, T2.3).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
class LedgerConstraintsIT {

  @Autowired JdbcClient jdbc;

  /** FR-1.1, NFR-DB-2: emails are unique ignoring case. */
  @Test
  void emailIsUniqueIgnoringCase() {
    String email = UUID.randomUUID() + "@Example.test";
    insertUser(jdbc, email);

    assertFails(
        () -> insertUser(jdbc, email.toLowerCase()), UNIQUE_VIOLATION, "users_email_lower_key");
  }

  /** FR-1.2, NFR-DB-2: one wallet per user per currency. */
  @Test
  void userHasOneWalletPerCurrency() {
    UUID user = insertUser(jdbc);
    insertWallet(jdbc, user, "INR");
    insertWallet(jdbc, user, "USD");

    assertFails(
        () -> insertWallet(jdbc, user, "INR"), UNIQUE_VIOLATION, "wallets_user_currency_key");
  }

  /** FR-1.2, NFR-DB-2: a user wallet belongs to an existing user. */
  @Test
  void walletReferencesUser() {
    assertFails(
        () -> insertWallet(jdbc, UUID.randomUUID(), "INR"),
        FOREIGN_KEY_VIOLATION,
        "wallets_user_fkey");
  }

  /** FR-1.7, NFR-DB-2: one system account per currency, because NULLs are not distinct. */
  @Test
  void oneSystemAccountPerCurrency() {
    String currency = uniqueCurrency();
    insertWallet(jdbc, null, currency);

    assertFails(
        () -> insertWallet(jdbc, null, currency), UNIQUE_VIOLATION, "wallets_user_currency_key");
  }

  /** FR-1.7: the startup insert, run twice, leaves exactly one system account per currency. */
  @Test
  void startupInsertIsIdempotent() {
    String currency = uniqueCurrency();
    String startupInsert =
        "INSERT INTO wallets (id, user_id, currency, created_at)"
            + " VALUES (:id, NULL, :currency, now()) ON CONFLICT DO NOTHING";

    int first =
        jdbc.sql(startupInsert).param("id", UUID.randomUUID()).param("currency", currency).update();
    int second =
        jdbc.sql(startupInsert).param("id", UUID.randomUUID()).param("currency", currency).update();

    assertThat(first).isEqualTo(1);
    assertThat(second).isZero();
    assertThat(systemAccounts(currency)).isEqualTo(1);
  }

  /** NFR-INT-5, BR-2, NFR-DB-2: user wallets never go negative; system accounts may. */
  @Test
  void onlySystemAccountsMayGoNegative() {
    UUID userWallet = insertWallet(jdbc, insertUser(jdbc), "INR");
    UUID systemAccount = insertWallet(jdbc, null, uniqueCurrency());

    assertFails(() -> setBalance(userWallet, -1), CHECK_VIOLATION, "wallets_balance_check");
    setBalance(systemAccount, -500);
    assertThat(balance(systemAccount)).isEqualTo(-500);
  }

  /** NFR-DB-2: an entry's currency always matches its wallet's. */
  @Test
  void entryCurrencyMatchesWallet() {
    UUID wallet = insertWallet(jdbc, insertUser(jdbc), "INR");
    UUID tx = insertTransfer(jdbc);

    assertFails(
        () -> insertEntry(jdbc, tx, wallet, "USD", 100, 1),
        FOREIGN_KEY_VIOLATION,
        "ledger_entries_wallet_currency_fkey");
  }

  /** NFR-DB-2: entries reference an existing transaction. */
  @Test
  void entryReferencesTransaction() {
    UUID wallet = insertWallet(jdbc, insertUser(jdbc), "INR");

    assertFails(
        () -> insertEntry(jdbc, UUID.randomUUID(), wallet, "INR", 100, 1),
        FOREIGN_KEY_VIOLATION,
        "ledger_entries_transaction_fkey");
  }

  /** NFR-DB-2, TBD-2: an entry amount is never zero. */
  @Test
  void entryAmountIsNeverZero() {
    UUID wallet = insertWallet(jdbc, insertUser(jdbc), "INR");
    UUID tx = insertTransfer(jdbc);

    assertFails(
        () -> insertEntry(jdbc, tx, wallet, "INR", 0, 1),
        CHECK_VIOLATION,
        "ledger_entries_amount_check");
  }

  /** FR-4.6, FR-1.5: each wallet's sequence starts at 1 and never repeats. */
  @Test
  void sequenceStartsAtOneAndIsUniquePerWallet() {
    UUID wallet = insertWallet(jdbc, insertUser(jdbc), "INR");
    UUID other = insertWallet(jdbc, insertUser(jdbc), "INR");
    UUID tx = insertTransfer(jdbc);
    insertEntry(jdbc, tx, wallet, "INR", 100, 1);
    insertEntry(jdbc, tx, other, "INR", -100, 1);

    assertFails(
        () -> insertEntry(jdbc, tx, wallet, "INR", 5, 0),
        CHECK_VIOLATION,
        "ledger_entries_seq_check");
    assertFails(
        () -> insertEntry(jdbc, tx, wallet, "INR", 5, 1),
        UNIQUE_VIOLATION,
        "ledger_entries_wallet_seq_key");
  }

  /** FR-4.6, ADR-0008: the stored HMAC is 32 bytes. */
  @Test
  void hmacIsThirtyTwoBytes() {
    UUID wallet = insertWallet(jdbc, insertUser(jdbc), "INR");
    UUID tx = insertTransfer(jdbc);

    assertFails(
        () -> insertEntry(jdbc, tx, wallet, "INR", 100, 1, new byte[31]),
        CHECK_VIOLATION,
        "ledger_entries_hmac_check");
  }

  /** FR-4.5: a transaction's type is DEPOSIT, TRANSFER or REVERSAL. */
  @Test
  void transactionTypeIsChecked() {
    assertFails(
        () -> insertTransaction(jdbc, "REFUND", null),
        CHECK_VIOLATION,
        "ledger_transactions_type_check");
  }

  /** FR-4.2, FR-4.5: only a REVERSAL points to an original, and every REVERSAL does. */
  @Test
  void reversalReferenceMatchesType() {
    UUID original = insertTransfer(jdbc);

    assertFails(
        () -> insertTransaction(jdbc, "REVERSAL", null),
        CHECK_VIOLATION,
        "ledger_transactions_reversal_check");
    assertFails(
        () -> insertTransaction(jdbc, "TRANSFER", original),
        CHECK_VIOLATION,
        "ledger_transactions_reversal_check");
  }

  /** FR-4.3, NFR-DB-2: a transaction is reversed at most once. */
  @Test
  void transactionIsReversedAtMostOnce() {
    UUID original = insertTransfer(jdbc);
    insertTransaction(jdbc, "REVERSAL", original);

    assertFails(
        () -> insertTransaction(jdbc, "REVERSAL", original),
        UNIQUE_VIOLATION,
        "ledger_transactions_reverses_key");
  }

  /** FR-4.2, NFR-DB-2: a reversal points to a transaction that exists. */
  @Test
  void reversalReferencesAnExistingTransaction() {
    assertFails(
        () -> insertTransaction(jdbc, "REVERSAL", UUID.randomUUID()),
        FOREIGN_KEY_VIOLATION,
        "ledger_transactions_reverses_fkey");
  }

  /** FR-2.6, FR-2.10, ADR-0007: only stored statuses, and a 32-byte fingerprint. */
  @Test
  void idempotencyRecordIsChecked() {
    assertFails(
        () -> insertIdempotencyRecord(new byte[32], 500),
        CHECK_VIOLATION,
        "idempotency_keys_status_check");
    assertFails(
        () -> insertIdempotencyRecord(new byte[31], 201),
        CHECK_VIOLATION,
        "idempotency_keys_fingerprint_check");
  }

  /** FR-4.6, ADR-0008: the HMAC key check value is 32 bytes; other rows aren't limited. */
  @Test
  void keyCheckValueIsThirtyTwoBytes() {
    assertFails(
        () -> insertMetadata("hmac_key_check", new byte[31]),
        CHECK_VIOLATION,
        "ledger_metadata_key_check_length_check");
    insertMetadata("test_" + UUID.randomUUID(), new byte[5]);
  }

  /** ADR-0010: the three constraints mapped to error codes exist under these names. */
  @Test
  void errorCodeConstraintsHaveTheirNames() {
    List<String> constraints =
        jdbc.sql(
                "SELECT conname FROM pg_constraint"
                    + " WHERE conname IN ('wallets_user_currency_key',"
                    + " 'ledger_transactions_reverses_key')")
            .query(String.class)
            .list();
    List<String> indexes =
        jdbc.sql(
                "SELECT indexname FROM pg_indexes"
                    + " WHERE tablename = 'users' AND indexname = 'users_email_lower_key'")
            .query(String.class)
            .list();

    assertThat(constraints)
        .containsExactlyInAnyOrder("wallets_user_currency_key", "ledger_transactions_reverses_key");
    assertThat(indexes).containsExactly("users_email_lower_key");
  }

  private void setBalance(UUID wallet, long balance) {
    jdbc.sql("UPDATE wallets SET balance_minor = :balance WHERE id = :id")
        .param("balance", balance)
        .param("id", wallet)
        .update();
  }

  private long balance(UUID wallet) {
    return jdbc.sql("SELECT balance_minor FROM wallets WHERE id = :id")
        .param("id", wallet)
        .query(Long.class)
        .single();
  }

  private long systemAccounts(String currency) {
    return jdbc.sql("SELECT count(*) FROM wallets WHERE user_id IS NULL AND currency = :currency")
        .param("currency", currency)
        .query(Long.class)
        .single();
  }

  private void insertIdempotencyRecord(byte[] fingerprint, int status) {
    jdbc.sql(
            "INSERT INTO idempotency_keys (idempotency_key, request_fingerprint, response_status,"
                + " response_content_type, response_body, created_at)"
                + " VALUES (:key, :fingerprint, :status, 'application/json', '{}', now())")
        .param("key", UUID.randomUUID().toString())
        .param("fingerprint", fingerprint)
        .param("status", status)
        .update();
  }

  private void insertMetadata(String name, byte[] value) {
    jdbc.sql("INSERT INTO ledger_metadata (name, value, created_at) VALUES (:name, :value, now())")
        .param("name", name)
        .param("value", value)
        .update();
  }
}
