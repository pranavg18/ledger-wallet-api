package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.EntryHashInput;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.ReconciliationQueries;
import com.ledgerwallet.service.ReconciliationReport.Status;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * NFR-PERF-2: reconciliation over 100,000 entries completes in under 5 seconds.
 *
 * <p>Each subclass gets its own fresh database, fills it with 100,000 genuine entries (50,000
 * deposits with real chained HMACs and correct cached balances), then runs {@code VACUUM ANALYZE}
 * to reach the steady state a live ledger is in. Straight after a bulk load, PostgreSQL's
 * visibility map and statistics haven't caught up, and that one-off state isn't what NFR-PERF-2
 * measures. After one warm-up run, the median of three timed runs must be under 5 seconds, and the
 * report must be BALANCED.
 */
abstract class ReconciliationPerformanceSupport {

  static final long BUDGET_MILLIS = 5_000;

  private static final Instant START = Instant.parse("2026-11-29T10:00:00Z");
  private static final HmacSha256EntryHasher HASHER =
      new HmacSha256EntryHasher("performance-it-key".getBytes(StandardCharsets.UTF_8));

  @Autowired ReconciliationQueries queries;
  @Autowired PlatformTransactionManager transactions;
  @Autowired PostgreSQLContainer postgres;

  /**
   * Loads 100,000 entries, half on the system account and half spread over {@code userWallets},
   * then asserts the NFR-PERF-2 budget.
   */
  void assertReconcilesWithinBudget(int userWallets) throws Exception {
    load(userWallets, 50_000);
    ReconciliationService service =
        new ReconciliationService(
            queries, new HmacHashChainService(queries, HASHER), transactions, () -> START);

    ReconciliationReport warmUp = service.reconcile();
    long[] millis = new long[3];
    for (int i = 0; i < millis.length; i++) {
      long started = System.nanoTime();
      ReconciliationReport report = service.reconcile();
      millis[i] = (System.nanoTime() - started) / 1_000_000;
      assertThat(report.status()).isEqualTo(Status.BALANCED);
    }
    Arrays.sort(millis);
    // Printed on every run, so CI logs carry the evidence for docs/testing.md.
    System.out.printf(
        "NFR-PERF-2: %d wallets, 100,000 entries: runs %s ms, median %d ms (budget %d ms)%n",
        userWallets + 1, Arrays.toString(millis), millis[1], BUDGET_MILLIS);

    assertThat(warmUp.counts().entries()).isEqualTo(100_000);
    assertThat(millis[1])
        .as("median of %s ms for %d wallets", Arrays.toString(millis), userWallets + 1)
        .isLessThan(BUDGET_MILLIS);
  }

  /** Writes users, wallets, transactions and genuinely chained entries in batches. */
  private void load(int userWallets, int deposits) throws Exception {
    String url = postgres.getJdbcUrl() + "&reWriteBatchedInserts=true";
    try (Connection c =
        DriverManager.getConnection(
            url, TestcontainersConfiguration.APP_ROLE, TestcontainersConfiguration.APP_ROLE)) {
      c.setAutoCommit(false);
      Timestamp now = Timestamp.from(START);
      UUID system = startupSystemAccount(c);
      List<UUID> users = new ArrayList<>();
      for (int i = 0; i < userWallets; i++) {
        users.add(UUID.randomUUID());
      }
      try (PreparedStatement insert =
          c.prepareStatement(
              "INSERT INTO users (id, name, email, created_at) VALUES (?, 'P', ?, ?)")) {
        for (UUID id : users) {
          insert.setObject(1, id);
          insert.setString(2, id + "@perf.test");
          insert.setTimestamp(3, now);
          insert.addBatch();
        }
        insert.executeBatch();
      }
      Map<UUID, Long> balances = new HashMap<>();
      Map<UUID, Long> seqs = new HashMap<>();
      Map<UUID, byte[]> heads = new HashMap<>();
      try (PreparedStatement tx =
              c.prepareStatement(
                  "INSERT INTO ledger_transactions (id, type, idempotency_key, created_at)"
                      + " VALUES (?, 'DEPOSIT', ?, ?)");
          PreparedStatement entry =
              c.prepareStatement(
                  "INSERT INTO ledger_entries (id, transaction_id, wallet_id, currency,"
                      + " amount_minor, seq, hmac) VALUES (?, ?, ?, 'INR', ?, ?, ?)")) {
        for (int i = 0; i < deposits; i++) {
          UUID txId = UUID.randomUUID();
          Instant at = START.plusSeconds(i);
          long amount = 1 + (i % 100);
          tx.setObject(1, txId);
          tx.setString(2, "perf-" + i);
          tx.setObject(3, OffsetDateTime.ofInstant(at, ZoneOffset.UTC));
          tx.addBatch();
          addEntry(entry, system, -amount, txId, at, "perf-" + i, balances, seqs, heads);
          addEntry(
              entry,
              users.get(i % userWallets),
              amount,
              txId,
              at,
              "perf-" + i,
              balances,
              seqs,
              heads);
        }
        tx.executeBatch();
        insertWallets(c, system, users, balances, now);
        entry.executeBatch();
      }
      c.commit();
    }
    try (Connection owner =
            DriverManager.getConnection(
                postgres.getJdbcUrl(),
                TestcontainersConfiguration.OWNER_ROLE,
                TestcontainersConfiguration.OWNER_ROLE);
        Statement s = owner.createStatement()) {
      s.execute("VACUUM ANALYZE");
    }
  }

  private static void addEntry(
      PreparedStatement entry,
      UUID wallet,
      long amount,
      UUID txId,
      Instant at,
      String key,
      Map<UUID, Long> balances,
      Map<UUID, Long> seqs,
      Map<UUID, byte[]> heads)
      throws Exception {
    long seq = seqs.merge(wallet, 1L, Long::sum);
    UUID id = UUID.randomUUID();
    byte[] hmac =
        HASHER.hash(
            new EntryHashInput(
                id, wallet, seq, "INR", amount, txId, "DEPOSIT", at, key, null, null),
            heads.getOrDefault(wallet, EntryHasher.genesis()));
    heads.put(wallet, hmac);
    balances.merge(wallet, amount, Long::sum);
    entry.setObject(1, id);
    entry.setObject(2, txId);
    entry.setObject(3, wallet);
    entry.setLong(4, amount);
    entry.setLong(5, seq);
    entry.setBytes(6, hmac);
    entry.addBatch();
  }

  /**
   * User wallets go in before the entries, which reference them, with their final balances; the
   * startup system account gets its final balance.
   */
  private static void insertWallets(
      Connection c, UUID system, List<UUID> users, Map<UUID, Long> balances, Timestamp now)
      throws Exception {
    try (PreparedStatement insert =
        c.prepareStatement(
            "INSERT INTO wallets (id, user_id, currency, balance_minor, created_at)"
                + " VALUES (?, ?, 'INR', ?, ?)")) {
      for (UUID user : users) {
        insert.setObject(1, user);
        insert.setObject(2, user);
        insert.setLong(3, balances.getOrDefault(user, 0L));
        insert.setTimestamp(4, now);
        insert.addBatch();
      }
      insert.executeBatch();
    }
    try (PreparedStatement update =
        c.prepareStatement("UPDATE wallets SET balance_minor = ? WHERE id = ?")) {
      update.setLong(1, balances.getOrDefault(system, 0L));
      update.setObject(2, system);
      update.executeUpdate();
    }
  }

  /**
   * The INR system funding account {@code SystemAccountInitializer} created at startup (FR-1.7).
   */
  private static UUID startupSystemAccount(Connection c) throws Exception {
    try (PreparedStatement select =
            c.prepareStatement(
                "SELECT id FROM wallets WHERE user_id IS NULL AND currency = 'INR'");
        java.sql.ResultSet rs = select.executeQuery()) {
      if (!rs.next()) {
        throw new IllegalStateException(
            "no INR system account; SystemAccountInitializer should have created it (FR-1.7)");
      }
      return rs.getObject(1, UUID.class);
    }
  }
}
