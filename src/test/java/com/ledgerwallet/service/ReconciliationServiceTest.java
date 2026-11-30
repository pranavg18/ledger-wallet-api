package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.domain.DiscrepancyType;
import com.ledgerwallet.repository.ReconciliationQueries;
import com.ledgerwallet.service.ReconciliationReport.Status;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** Reconciliation builds the FR-5.6 report from one snapshot (FR-5, FR-5.1). */
class ReconciliationServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-29T10:15:30.123456Z");
  private static final UUID SYSTEM = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final String HASH = "ab".repeat(32);

  /** FR-5.6: a clean ledger is BALANCED, with its counts, totals and time. */
  @Test
  void reportsBalancedForACleanLedger() {
    FakeQueries queries = new FakeQueries();
    queries.totals = List.of(new ReconciliationQueries.CurrencyTotal("INR", 1_300, 1_300));
    queries.counts = new ReconciliationQueries.LedgerCounts(2, 4, 3);

    ReconciliationReport report = service(queries, Map.of()).reconcile();

    assertThat(report.status()).isEqualTo(Status.BALANCED);
    assertThat(report.discrepancies()).isEmpty();
    assertThat(report.totals())
        .containsExactly(new ReconciliationReport.Total("INR", 1_300, 1_300));
    assertThat(report.counts()).isEqualTo(new ReconciliationReport.Counts(2, 4, 3));
    assertThat(report.checkedAt()).isEqualTo(NOW);
  }

  /** FR-5.2 to FR-5.5: every kind of finding is reported, in check order. */
  @Test
  void reportsEveryKindOfDiscrepancyInCheckOrder() {
    FakeQueries queries = new FakeQueries();
    UUID tx = UUID.randomUUID();
    UUID entry = UUID.randomUUID();
    queries.totals =
        List.of(
            new ReconciliationQueries.CurrencyTotal("INR", 100, 105),
            new ReconciliationQueries.CurrencyTotal("USD", 50, 50));
    queries.unbalanced = List.of(Discrepancy.unbalancedTransaction(tx, 5));
    queries.mismatches = List.of(Discrepancy.balanceMismatch(USER, 105, 100));
    Map<UUID, List<Discrepancy>> chains =
        Map.of(USER, List.of(Discrepancy.hashChainBroken(entry, HASH, "cd".repeat(32))));

    ReconciliationReport report = service(queries, chains).reconcile();

    assertThat(report.status()).isEqualTo(Status.DISCREPANCY);
    assertThat(report.discrepancies())
        .extracting(Discrepancy::type)
        .containsExactly(
            DiscrepancyType.CURRENCY_NOT_ZERO,
            DiscrepancyType.UNBALANCED_TRANSACTION,
            DiscrepancyType.BALANCE_MISMATCH,
            DiscrepancyType.HASH_CHAIN_BROKEN);
    assertThat(report.discrepancies().get(0)).isEqualTo(Discrepancy.currencyNotZero("INR", 5));
  }

  /** FR-5.5, NFR-PERF-2: all chains are verified in one pass, never wallet by wallet. */
  @Test
  void verifiesEveryChainInOnePass() {
    FakeQueries queries = new FakeQueries();
    queries.wallets = List.of(SYSTEM, USER);
    RecordingChains chains = new RecordingChains(Map.of());

    new ReconciliationService(queries, chains, new RecordingTransactions(queries), () -> NOW)
        .reconcile();

    assertThat(chains.verifyAllCalls).isEqualTo(1);
    assertThat(chains.walked).isEmpty();
  }

  /** FR-5.1: everything runs in one new, read-only REPEATABLE READ transaction. */
  @Test
  void readsEverythingInOneReadOnlyRepeatableReadTransaction() {
    FakeQueries queries = new FakeQueries();
    queries.wallets = List.of(USER);
    RecordingTransactions transactions = new RecordingTransactions(queries);

    new ReconciliationService(queries, new RecordingChains(Map.of()), transactions, () -> NOW)
        .reconcile();

    assertThat(transactions.begun).isEqualTo(1);
    TransactionDefinition definition = transactions.definition;
    assertThat(definition.getIsolationLevel())
        .isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    assertThat(definition.isReadOnly()).isTrue();
    assertThat(definition.getPropagationBehavior())
        .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    assertThat(queries.callsOutsideTransaction).isZero();
    assertThat(transactions.committed).isTrue();
  }

  /** FR-5.6: a report can't claim BALANCED while listing discrepancies, or the reverse. */
  @Test
  void rejectsAStatusThatContradictsTheFindings() {
    ReconciliationReport.Counts counts = new ReconciliationReport.Counts(0, 0, 0);
    List<Discrepancy> one = List.of(Discrepancy.currencyNotZero("INR", 1));

    assertThatThrownBy(() -> new ReconciliationReport(Status.BALANCED, NOW, counts, List.of(), one))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new ReconciliationReport(Status.DISCREPANCY, NOW, counts, List.of(), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static ReconciliationService service(
      FakeQueries queries, Map<UUID, List<Discrepancy>> chains) {
    queries.wallets = new ArrayList<>(chains.keySet());
    return new ReconciliationService(
        queries, new RecordingChains(chains), new RecordingTransactions(queries), () -> NOW);
  }

  /** Canned query results; counts calls made outside the transaction. */
  private static final class FakeQueries implements ReconciliationQueries {
    List<CurrencyTotal> totals = List.of();
    List<Discrepancy> unbalanced = List.of();
    List<Discrepancy> mismatches = List.of();
    List<UUID> wallets = List.of();
    LedgerCounts counts = new LedgerCounts(0, 0, 0);
    boolean inTransaction;
    int callsOutsideTransaction;

    private void call() {
      if (!inTransaction) {
        callsOutsideTransaction++;
      }
    }

    @Override
    public List<CurrencyTotal> currencyTotals() {
      call();
      return totals;
    }

    @Override
    public List<Discrepancy> unbalancedTransactions() {
      call();
      return unbalanced;
    }

    @Override
    public List<Discrepancy> balanceMismatches() {
      call();
      return mismatches;
    }

    @Override
    public LedgerCounts counts() {
      call();
      return counts;
    }

    @Override
    public List<UUID> walletIds() {
      call();
      return wallets;
    }

    @Override
    public List<StoredChainEntry> chainEntries(UUID walletId) {
      call();
      return List.of();
    }

    @Override
    public void forEachChainEntry(java.util.function.Consumer<StoredChainEntry> action) {
      call();
    }
  }

  /** Returns canned chain findings and records which wallets were walked. */
  private static final class RecordingChains implements HashChainService {
    final Map<UUID, List<Discrepancy>> findings;
    final List<UUID> walked = new ArrayList<>();

    RecordingChains(Map<UUID, List<Discrepancy>> findings) {
      this.findings = findings;
    }

    int verifyAllCalls;

    @Override
    public List<Discrepancy> verify(UUID walletId) {
      walked.add(walletId);
      return findings.getOrDefault(walletId, List.of());
    }

    @Override
    public List<Discrepancy> verifyAll() {
      verifyAllCalls++;
      return findings.values().stream().flatMap(List::stream).toList();
    }
  }

  /** Records the transaction definition and marks the fake queries as inside it. */
  private static final class RecordingTransactions implements PlatformTransactionManager {
    final FakeQueries queries;
    TransactionDefinition definition;
    int begun;
    boolean committed;

    RecordingTransactions(FakeQueries queries) {
      this.queries = queries;
    }

    @Override
    public TransactionStatus getTransaction(TransactionDefinition definition) {
      this.definition = definition;
      begun++;
      queries.inTransaction = true;
      return new SimpleTransactionStatus();
    }

    @Override
    public void commit(TransactionStatus status) {
      committed = true;
      queries.inTransaction = false;
    }

    @Override
    public void rollback(TransactionStatus status) {
      queries.inTransaction = false;
    }
  }
}
