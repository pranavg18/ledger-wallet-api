package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.domain.EntryHashInput;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.ReconciliationQueries;
import com.ledgerwallet.repository.ReconciliationQueries.CurrencyTotal;
import com.ledgerwallet.repository.ReconciliationQueries.LedgerCounts;
import com.ledgerwallet.service.ReconciliationReport.Status;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * A full reconciliation on real PostgreSQL as {@code ledger_app} (FR-5, FR-5.1, FR-5.6).
 *
 * <p>Gets its own Spring context and fresh database (the property below appears nowhere else),
 * because a BALANCED result needs a ledger that only this class writes to. The tests run in order:
 * first a genuine ledger, then the snapshot test, which adds a broken transaction.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "ledger.test-database=reconciliation-service-only")
@TestMethodOrder(OrderAnnotation.class)
class ReconciliationServiceIT {

  private static final Instant NOW = Instant.parse("2026-11-29T10:15:30.123456Z");
  private static final HmacSha256EntryHasher HASHER =
      new HmacSha256EntryHasher("reconciliation-service-it-key".getBytes(StandardCharsets.UTF_8));

  /** IDs of the genuine ledger, shared between the ordered tests. */
  private static UUID walletA;

  @Autowired ReconciliationQueries queries;
  @Autowired PlatformTransactionManager transactions;
  @Autowired JdbcClient jdbc;
  @Autowired PostgreSQLContainer postgres;

  /** FR-5.6: a genuine deposit and transfer, with real HMACs and balances, is BALANCED. */
  @Test
  @Order(1)
  void reportsBalancedForAGenuineLedger() {
    Map<UUID, Head> heads = new HashMap<>();
    UUID system = wallet(null, -1_000);
    walletA = wallet(user(), 700);
    UUID walletB = wallet(user(), 300);
    post(heads, "DEPOSIT", Map.of(system, -1_000L, walletA, 1_000L));
    post(heads, "TRANSFER", Map.of(walletA, -300L, walletB, 300L));

    ReconciliationReport report = service(queries).reconcile();

    assertThat(report.discrepancies()).isEmpty();
    assertThat(report.status()).isEqualTo(Status.BALANCED);
    // Three wallets of this ledger, plus the USD and EUR system accounts created at startup.
    assertThat(report.counts()).isEqualTo(new ReconciliationReport.Counts(2, 4, 5));
    assertThat(report.totals())
        .containsExactly(new ReconciliationReport.Total("INR", 1_300, 1_300));
    assertThat(report.checkedAt()).isEqualTo(NOW);
  }

  /**
   * FR-5.1: a transaction another connection commits mid-run is invisible to that run, so it can't
   * cause a false discrepancy. The next run sees it.
   */
  @Test
  @Order(2)
  void readsOneSnapshotWhileAnotherTransactionCommits() {
    UUID[] committedMidRun = new UUID[1];
    ReconciliationQueries interrupting =
        new DelegatingQueries(queries) {
          @Override
          public List<CurrencyTotal> currencyTotals() {
            List<CurrencyTotal> totals = super.currencyTotals();
            committedMidRun[0] = commitOneSidedTransactionElsewhere(walletA);
            return totals;
          }
        };

    ReconciliationReport duringCommit = service(interrupting).reconcile();
    ReconciliationReport afterwards = service(queries).reconcile();

    assertThat(duringCommit.status()).isEqualTo(Status.BALANCED);
    assertThat(duringCommit.counts().transactions()).isEqualTo(2);
    assertThat(afterwards.status()).isEqualTo(Status.DISCREPANCY);
    assertThat(afterwards.discrepancies())
        .contains(Discrepancy.unbalancedTransaction(committedMidRun[0], 5));
  }

  // --- helpers -----------------------------------------------------------------------------

  private ReconciliationService service(ReconciliationQueries source) {
    return new ReconciliationService(
        source, new HmacHashChainService(source, HASHER), transactions, () -> NOW);
  }

  /** Commits a +5 entry with no counter-entry, on its own autocommit connection as ledger_app. */
  private UUID commitOneSidedTransactionElsewhere(UUID wallet) {
    UUID tx = UUID.randomUUID();
    try (Connection other =
        DriverManager.getConnection(
            postgres.getJdbcUrl(),
            TestcontainersConfiguration.APP_ROLE,
            TestcontainersConfiguration.APP_ROLE)) {
      try (PreparedStatement p =
          other.prepareStatement(
              "INSERT INTO ledger_transactions (id, type, idempotency_key, created_at)"
                  + " VALUES (?, 'DEPOSIT', ?, now())")) {
        p.setObject(1, tx);
        p.setString(2, "mid-run-" + tx);
        p.executeUpdate();
      }
      try (PreparedStatement p =
          other.prepareStatement(
              "INSERT INTO ledger_entries (id, transaction_id, wallet_id, currency, amount_minor,"
                  + " seq, hmac) VALUES (?, ?, ?, 'INR', 5, 3, ?)")) {
        p.setObject(1, UUID.randomUUID());
        p.setObject(2, tx);
        p.setObject(3, wallet);
        p.setBytes(4, new byte[32]);
        p.executeUpdate();
      }
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    return tx;
  }

  private record Head(long seq, byte[] hmac) {}

  private UUID user() {
    UUID id = UUID.randomUUID();
    jdbc.sql("INSERT INTO users (id, name, email, created_at) VALUES (:id, 'Recon', :email, now())")
        .param("id", id)
        .param("email", id + "@example.test")
        .update();
    return id;
  }

  /**
   * A user wallet, or for {@code userId} null the INR system funding account that {@code
   * SystemAccountInitializer} created at startup (FR-1.7), with its balance set.
   */
  private UUID wallet(UUID userId, long balance) {
    if (userId == null) {
      UUID system =
          jdbc.sql("SELECT id FROM wallets WHERE user_id IS NULL AND currency = 'INR'")
              .query(UUID.class)
              .single();
      jdbc.sql("UPDATE wallets SET balance_minor = :balance WHERE id = :id")
          .param("balance", balance)
          .param("id", system)
          .update();
      return system;
    }
    UUID id = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO wallets (id, user_id, currency, balance_minor, created_at)"
                + " VALUES (:id, :userId, 'INR', :balance, now())")
        .param("id", id)
        .param("userId", userId, Types.OTHER)
        .param("balance", balance)
        .update();
    return id;
  }

  /** Writes one transaction with genuine, correctly chained HMACs on each wallet. */
  private void post(Map<UUID, Head> heads, String type, Map<UUID, Long> amounts) {
    UUID tx = UUID.randomUUID();
    Instant at = NOW.plusSeconds(heads.size() + 1);
    jdbc.sql(
            "INSERT INTO ledger_transactions (id, type, idempotency_key, created_at)"
                + " VALUES (:id, :type, :key, :at)")
        .param("id", tx)
        .param("type", type)
        .param("key", "svc-" + tx)
        .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
        .update();
    amounts.forEach((wallet, amount) -> {
      Head head = heads.getOrDefault(wallet, new Head(0, EntryHasher.genesis()));
      EntryHashInput input =
          new EntryHashInput(
              UUID.randomUUID(),
              wallet,
              head.seq() + 1,
              "INR",
              amount,
              tx,
              type,
              at,
              "svc-" + tx,
              null,
              null);
      byte[] hmac = HASHER.hash(input, head.hmac());
      jdbc.sql(
              "INSERT INTO ledger_entries (id, transaction_id, wallet_id, currency,"
                  + " amount_minor, seq, hmac) VALUES (:id, :tx, :wallet, 'INR', :amount,"
                  + " :seq, :hmac)")
          .param("id", input.entryId())
          .param("tx", tx)
          .param("wallet", wallet)
          .param("amount", amount)
          .param("seq", input.seq())
          .param("hmac", hmac)
          .update();
      heads.put(wallet, new Head(input.seq(), hmac));
    });
  }

  /** Forwards every query, so a test can override one. */
  private static class DelegatingQueries implements ReconciliationQueries {
    private final ReconciliationQueries delegate;

    DelegatingQueries(ReconciliationQueries delegate) {
      this.delegate = delegate;
    }

    @Override
    public List<CurrencyTotal> currencyTotals() {
      return delegate.currencyTotals();
    }

    @Override
    public List<Discrepancy> unbalancedTransactions() {
      return delegate.unbalancedTransactions();
    }

    @Override
    public List<Discrepancy> balanceMismatches() {
      return delegate.balanceMismatches();
    }

    @Override
    public LedgerCounts counts() {
      return delegate.counts();
    }

    @Override
    public List<UUID> walletIds() {
      return delegate.walletIds();
    }

    @Override
    public List<StoredChainEntry> chainEntries(UUID walletId) {
      return delegate.chainEntries(walletId);
    }

    @Override
    public void forEachChainEntry(java.util.function.Consumer<StoredChainEntry> action) {
      delegate.forEachChainEntry(action);
    }
  }
}
