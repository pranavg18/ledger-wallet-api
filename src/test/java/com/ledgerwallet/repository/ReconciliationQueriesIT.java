package com.ledgerwallet.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.domain.DiscrepancyType;
import com.ledgerwallet.domain.EntryHashInput;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.ReconciliationQueries.CurrencyTotal;
import com.ledgerwallet.repository.ReconciliationQueries.LedgerCounts;
import com.ledgerwallet.repository.ReconciliationQueries.StoredChainEntry;
import com.ledgerwallet.service.HmacHashChainService;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The reconciliation queries against the real V1 schema, through the application's own connection
 * as {@code ledger_app} (FR-5.2 to FR-5.6, NFR-INT-1, NFR-INT-4).
 *
 * <p>The database is shared with the other schema ITs, so every test uses its own currency code and
 * only asserts on rows it created. The corruption tests tamper as {@code ledger_owner} with the
 * append-only trigger disabled inside their own transaction, the threat FR-4.6 detects (ADR-0008
 * §4).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
class ReconciliationQueriesIT {

  private static final AtomicInteger CURRENCY = new AtomicInteger();
  private static final HmacSha256EntryHasher HASHER =
      new HmacSha256EntryHasher("reconciliation-it-key".getBytes(StandardCharsets.UTF_8));
  private static final Instant AT = Instant.parse("2026-11-29T10:15:30.123456Z");

  @Autowired JdbcClient jdbc;
  @Autowired ReconciliationQueries queries;
  @Autowired PostgreSQLContainer postgres;

  /** FR-5.2, FR-5.6: a deposit and a transfer give equal, non-negative debit and credit totals. */
  @Test
  void totalsDebitsAndCreditsPerCurrency() {
    String currency = uniqueCurrency();
    UUID system = wallet(null, currency, -1_000);
    UUID a = wallet(user(), currency, 700);
    UUID b = wallet(user(), currency, 300);
    post("DEPOSIT", currency, new long[][] {{0, -1_000}, {1, 1_000}}, system, a);
    post("TRANSFER", currency, new long[][] {{0, -300}, {1, 300}}, a, b);

    assertThat(total(currency)).isEqualTo(new CurrencyTotal(currency, 1_300, 1_300));
  }

  /** FR-5.2: a one-sided entry makes credits exceed debits for that currency. */
  @Test
  void totalsShowAOneSidedEntry() {
    String currency = uniqueCurrency();
    UUID a = wallet(user(), currency, 5);
    post("DEPOSIT", currency, new long[][] {{0, 5}}, a);

    assertThat(total(currency)).isEqualTo(new CurrencyTotal(currency, 0, 5));
  }

  /** FR-5.3, NFR-INT-1: only the transaction that doesn't sum to zero is reported. */
  @Test
  void findsAnUnbalancedTransaction() {
    String currency = uniqueCurrency();
    UUID a = wallet(user(), currency, 0);
    UUID b = wallet(user(), currency, 0);
    UUID balanced = post("TRANSFER", currency, new long[][] {{0, -40}, {1, 40}}, a, b);
    UUID unbalanced = post("TRANSFER", currency, new long[][] {{0, -40}, {1, 45}}, a, b);

    List<Discrepancy> found = queries.unbalancedTransactions();

    assertThat(found).contains(Discrepancy.unbalancedTransaction(unbalanced, 5));
    assertThat(found).extracting(Discrepancy::id).doesNotContain(balanced.toString());
  }

  /**
   * FR-5.3, NFR-INT-1: a transaction unbalanced in two currencies is one finding, carrying the
   * first currency's signed sum, so findings never duplicate.
   */
  @Test
  void reportsATransactionUnbalancedInTwoCurrenciesOnce() {
    String first = uniqueCurrency();
    String second = uniqueCurrency();
    UUID tx = transaction("TRANSFER", null, null);
    entryIn(tx, wallet(user(), first, 0), first, 500);
    entryIn(tx, wallet(user(), second, 0), second, 500);

    assertThat(queries.unbalancedTransactions())
        .filteredOn(d -> d.id().equals(tx.toString()))
        .containsExactly(Discrepancy.unbalancedTransaction(tx, 500));
  }

  /** NFR-INT-1: imbalances that cancel out across currencies are still reported. */
  @Test
  void stillReportsImbalancesThatOffsetAcrossCurrencies() {
    String first = uniqueCurrency();
    String second = uniqueCurrency();
    UUID tx = transaction("TRANSFER", null, null);
    entryIn(tx, wallet(user(), first, 0), first, 500);
    entryIn(tx, wallet(user(), second, 0), second, -500);

    assertThat(queries.unbalancedTransactions())
        .filteredOn(d -> d.id().equals(tx.toString()))
        .containsExactly(Discrepancy.unbalancedTransaction(tx, 500));
  }

  /** FR-5.4, NFR-INT-4: a stale cached balance is reported; correct and empty wallets are not. */
  @Test
  void findsAStaleCachedBalance() {
    String currency = uniqueCurrency();
    UUID system = wallet(null, currency, -1_500);
    UUID stale = wallet(user(), currency, 0);
    UUID correct = wallet(user(), currency, 500);
    UUID empty = wallet(user(), currency, 0);
    post(
        "DEPOSIT",
        currency,
        new long[][] {{0, -1_500}, {1, 1_000}, {2, 500}},
        system,
        stale,
        correct);

    List<Discrepancy> found = queries.balanceMismatches();

    assertThat(found).contains(Discrepancy.balanceMismatch(stale, 1_000, 0));
    assertThat(found)
        .extracting(Discrepancy::id)
        .doesNotContain(system.toString(), correct.toString(), empty.toString());
  }

  /** FR-5.6: counts move by exactly the rows a test adds. */
  @Test
  void countsTransactionsEntriesAndWallets() {
    LedgerCounts before = queries.counts();
    String currency = uniqueCurrency();
    UUID a = wallet(user(), currency, 0);
    UUID b = wallet(user(), currency, 0);
    post("TRANSFER", currency, new long[][] {{0, -1}, {1, 1}}, a, b);

    LedgerCounts after = queries.counts();

    assertThat(after.transactions() - before.transactions()).isEqualTo(1);
    assertThat(after.entries() - before.entries()).isEqualTo(2);
    assertThat(after.wallets() - before.wallets()).isEqualTo(2);
  }

  /** FR-5.5: every wallet is walked, system accounts included. */
  @Test
  void listsEveryWalletIncludingSystemAccounts() {
    String currency = uniqueCurrency();
    UUID system = wallet(null, currency, 0);
    UUID user = wallet(user(), currency, 0);

    assertThat(queries.walletIds()).contains(system, user);
  }

  /** FR-5.5, ADR-0008 §3: chain rows come back in seq order with every hashed field exact. */
  @Test
  void readsChainEntriesExactlyAsStored() {
    String currency = uniqueCurrency();
    UUID wallet = wallet(user(), currency, 0);
    List<EntryHashInput> written = chain(wallet, currency, 3);
    UUID original = written.get(0).transactionId();
    EntryHashInput reversal = reversalEntry(wallet, currency, 4, original);
    insertChained(reversal, queries.chainEntries(wallet).get(2).storedHmac());

    List<StoredChainEntry> read = queries.chainEntries(wallet);

    assertThat(read).extracting(e -> e.input().seq()).containsExactly(1L, 2L, 3L, 4L);
    assertThat(read.subList(0, 3))
        .extracting(StoredChainEntry::input)
        .containsExactlyElementsOf(written);
    assertThat(read.get(3).input()).isEqualTo(reversal);
    assertThat(read.get(0).storedHmac()).hasSize(EntryHasher.HASH_LENGTH);
  }

  /** FR-5.5, NFR-PERF-2: the streamed walk gives each wallet's entries together, in seq order. */
  @Test
  void streamsEveryChainGroupedByWalletInSeqOrder() {
    String currency = uniqueCurrency();
    UUID first = wallet(user(), currency, 0);
    UUID second = wallet(user(), currency, 0);
    chain(first, currency, 3);
    chain(second, currency, 2);
    List<StoredChainEntry> streamed = new ArrayList<>();

    queries.forEachChainEntry(streamed::add);

    for (UUID wallet : List.of(first, second)) {
      List<StoredChainEntry> mine =
          streamed.stream().filter(e -> e.input().walletId().equals(wallet)).toList();
      assertThat(mine)
          .extracting(StoredChainEntry::input)
          .containsExactlyElementsOf(
              queries.chainEntries(wallet).stream().map(StoredChainEntry::input).toList());
      int start = streamed.indexOf(mine.get(0));
      assertThat(streamed.subList(start, start + mine.size())).as("contiguous").isEqualTo(mine);
    }
  }

  /** FR-5.5: a genuine chain read from the database verifies with no discrepancies. */
  @Test
  void verifiesAGenuineChainEndToEnd() {
    String currency = uniqueCurrency();
    UUID wallet = wallet(user(), currency, 0);
    chain(wallet, currency, 5);

    assertThat(new HmacHashChainService(queries, HASHER).verify(wallet)).isEmpty();
  }

  /** FR-4.6, FR-5.5: an owner editing an entry with the trigger off is caught at that entry. */
  @Test
  void detectsAnEntryEditedByTheOwner() throws Exception {
    String currency = uniqueCurrency();
    UUID wallet = wallet(user(), currency, 0);
    List<EntryHashInput> written = chain(wallet, currency, 5);
    UUID edited = written.get(2).entryId();

    asOwnerWithTriggerOff("UPDATE ledger_entries SET amount_minor = 999999 WHERE id = ?", edited);

    List<Discrepancy> found = new HmacHashChainService(queries, HASHER).verify(wallet);
    assertThat(found)
        .extracting(Discrepancy::type)
        .containsExactly(DiscrepancyType.HASH_CHAIN_BROKEN);
    assertThat(found).extracting(Discrepancy::id).containsExactly(edited.toString());
  }

  /** FR-4.6, FR-5.5: an owner deleting an interior entry is caught at the next one. */
  @Test
  void detectsAnInteriorEntryDeletedByTheOwner() throws Exception {
    String currency = uniqueCurrency();
    UUID wallet = wallet(user(), currency, 0);
    List<EntryHashInput> written = chain(wallet, currency, 5);

    asOwnerWithTriggerOff("DELETE FROM ledger_entries WHERE id = ?", written.get(2).entryId());

    assertThat(new HmacHashChainService(queries, HASHER).verify(wallet))
        .extracting(Discrepancy::id)
        .containsExactly(written.get(3).entryId().toString());
  }

  // --- helpers -----------------------------------------------------------------------------

  /**
   * Currency codes starting with X, so they never clash with INR/USD/EUR or the Q codes of V1's
   * ITs.
   */
  private static String uniqueCurrency() {
    int n = CURRENCY.getAndIncrement();
    return "X" + (char) ('A' + (n / 26) % 26) + (char) ('A' + n % 26);
  }

  private CurrencyTotal total(String currency) {
    return queries.currencyTotals().stream()
        .filter(t -> t.currency().equals(currency))
        .findFirst()
        .orElseThrow();
  }

  private UUID user() {
    UUID id = UUID.randomUUID();
    jdbc.sql("INSERT INTO users (id, name, email, created_at) VALUES (:id, 'Recon', :email, now())")
        .param("id", id)
        .param("email", id + "@example.test")
        .update();
    return id;
  }

  private UUID wallet(UUID userId, String currency, long balance) {
    UUID id = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO wallets (id, user_id, currency, balance_minor, created_at)"
                + " VALUES (:id, :userId, :currency, :balance, now())")
        .param("id", id)
        .param("userId", userId, Types.OTHER)
        .param("currency", currency)
        .param("balance", balance)
        .update();
    return id;
  }

  /**
   * Posts one transaction. Each {@code {walletIndex, amount}} pair becomes an entry on that wallet,
   * appended to its chain with a placeholder HMAC; only the chain tests use real HMACs.
   */
  private UUID post(String type, String currency, long[][] entries, UUID... wallets) {
    UUID tx = transaction(type, null, null);
    for (long[] entry : entries) {
      UUID wallet = wallets[(int) entry[0]];
      long seq = nextSeq(wallet);
      insertEntry(UUID.randomUUID(), tx, wallet, currency, entry[1], seq, new byte[32]);
    }
    return tx;
  }

  private void entryIn(UUID tx, UUID wallet, String currency, long amount) {
    insertEntry(UUID.randomUUID(), tx, wallet, currency, amount, nextSeq(wallet), new byte[32]);
  }

  private long nextSeq(UUID walletId) {
    return jdbc.sql("SELECT COALESCE(MAX(seq), 0) + 1 FROM ledger_entries WHERE wallet_id = :w")
        .param("w", walletId)
        .query(Long.class)
        .single();
  }

  private UUID transaction(String type, String description, UUID reverses) {
    UUID id = UUID.randomUUID();
    insertTransaction(id, type, AT, "key-" + id, description, reverses);
    return id;
  }

  private void insertTransaction(
      UUID id, String type, Instant at, String key, String description, UUID reverses) {
    jdbc.sql(
            "INSERT INTO ledger_transactions"
                + " (id, type, description, idempotency_key, reverses_transaction_id, created_at)"
                + " VALUES (:id, :type, :description, :key, :reverses, :at)")
        .param("id", id)
        .param("type", type)
        .param("description", description)
        .param("key", key)
        .param("reverses", reverses, Types.OTHER)
        .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
        .update();
  }

  private void insertEntry(
      UUID id, UUID tx, UUID wallet, String currency, long amount, long seq, byte[] hmac) {
    jdbc.sql(
            "INSERT INTO ledger_entries"
                + " (id, transaction_id, wallet_id, currency, amount_minor, seq, hmac)"
                + " VALUES (:id, :tx, :wallet, :currency, :amount, :seq, :hmac)")
        .param("id", id)
        .param("tx", tx)
        .param("wallet", wallet)
        .param("currency", currency)
        .param("amount", amount)
        .param("seq", seq)
        .param("hmac", hmac)
        .update();
  }

  /** Writes a genuine chain of {@code length} one-entry transactions with real HMACs. */
  private List<EntryHashInput> chain(UUID wallet, String currency, int length) {
    List<EntryHashInput> written = new ArrayList<>();
    byte[] previous = EntryHasher.genesis();
    for (int seq = 1; seq <= length; seq++) {
      EntryHashInput input =
          new EntryHashInput(
              UUID.randomUUID(),
              wallet,
              seq,
              currency,
              seq * 10L,
              UUID.randomUUID(),
              "DEPOSIT",
              AT.plusSeconds(seq),
              "chain-key-" + seq,
              seq % 2 == 0 ? "note " + seq : null,
              null);
      previous = insertChained(input, previous);
      written.add(input);
    }
    return written;
  }

  private EntryHashInput reversalEntry(UUID wallet, String currency, long seq, UUID original) {
    return new EntryHashInput(
        UUID.randomUUID(),
        wallet,
        seq,
        currency,
        -10,
        UUID.randomUUID(),
        "REVERSAL",
        AT.plusSeconds(100),
        "reversal-key",
        "Refund – café ₹",
        original);
  }

  /** Inserts the entry and its transaction with the real HMAC; returns that HMAC. */
  private byte[] insertChained(EntryHashInput e, byte[] previous) {
    byte[] hmac = HASHER.hash(e, previous);
    insertTransaction(
        e.transactionId(),
        e.transactionType(),
        e.transactionCreatedAt(),
        e.idempotencyKey(),
        e.description(),
        e.reversesTransactionId());
    insertEntry(
        e.entryId(), e.transactionId(), e.walletId(), e.currency(), e.amountMinor(), e.seq(), hmac);
    return hmac;
  }

  /**
   * Runs one statement as the table owner with the append-only trigger disabled, all inside one
   * transaction, so no other connection ever sees the trigger off (the FR-4.1 threat model).
   */
  private void asOwnerWithTriggerOff(String sql, UUID id) throws Exception {
    try (Connection owner =
        DriverManager.getConnection(
            postgres.getJdbcUrl(),
            TestcontainersConfiguration.OWNER_ROLE,
            TestcontainersConfiguration.OWNER_ROLE)) {
      owner.setAutoCommit(false);
      try (Statement s = owner.createStatement()) {
        s.execute("ALTER TABLE ledger_entries DISABLE TRIGGER ledger_entries_reject_update_delete");
      }
      try (PreparedStatement p = owner.prepareStatement(sql)) {
        p.setObject(1, id);
        assertThat(p.executeUpdate()).isEqualTo(1);
      }
      try (Statement s = owner.createStatement()) {
        s.execute(
            "ALTER TABLE ledger_entries ENABLE ALWAYS TRIGGER ledger_entries_reject_update_delete");
      }
      owner.commit();
    }
  }
}
