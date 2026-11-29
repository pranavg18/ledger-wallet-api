package com.ledgerwallet.service;

import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.repository.ReconciliationQueries;
import com.ledgerwallet.repository.ReconciliationQueries.CurrencyTotal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a full reconciliation (FR-5): every check reads one consistent snapshot, and nothing is ever
 * written.
 *
 * <p>All queries run inside a single new, read-only REPEATABLE READ transaction (FR-5.1). So a
 * transfer that commits while the scan is running is either wholly in the report or wholly out of
 * it, and can't cause a false discrepancy. The transaction is {@code REQUIRES_NEW}, so it gets its
 * own snapshot even if a caller is already in a transaction. The checks, in report order:
 *
 * <ol>
 *   <li>FR-5.2: every currency's entries sum to zero, i.e. debits equal credits;
 *   <li>FR-5.3: every transaction sums to zero, per currency;
 *   <li>FR-5.4: every wallet's cached balance equals the sum of its entries;
 *   <li>FR-5.5: every wallet's hash chain, system accounts included, in one streamed pass, so the
 *       cost doesn't grow with the number of wallets (NFR-PERF-2).
 * </ol>
 *
 * <p>Not a Spring bean yet: the wiring, with {@code Clock} (#98) and the hasher bean (#95), comes
 * with the {@code GET /api/v1/admin/reconciliation} endpoint.
 */
public class ReconciliationService {

  private final ReconciliationQueries queries;
  private final HashChainService chains;
  private final TransactionTemplate snapshot;
  private final Supplier<Instant> clock;

  /**
   * Creates the service.
   *
   * @param clock the current time, truncated to microseconds (the {@code Clock} provider)
   */
  public ReconciliationService(
      ReconciliationQueries queries,
      HashChainService chains,
      PlatformTransactionManager transactionManager,
      Supplier<Instant> clock) {
    this.queries = queries;
    this.chains = chains;
    this.clock = clock;
    this.snapshot = new TransactionTemplate(transactionManager);
    snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    snapshot.setReadOnly(true);
    snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  /** Runs every FR-5 check in one snapshot and returns the report. */
  public ReconciliationReport reconcile() {
    Instant checkedAt = clock.get();
    return snapshot.execute(transaction -> {
      List<CurrencyTotal> totals = queries.currencyTotals();
      List<Discrepancy> found = new ArrayList<>();
      for (CurrencyTotal total : totals) {
        if (total.debitsMinor() != total.creditsMinor()) {
          found.add(
              Discrepancy.currencyNotZero(
                  total.currency(), Math.subtractExact(total.creditsMinor(), total.debitsMinor())));
        }
      }
      found.addAll(queries.unbalancedTransactions());
      found.addAll(queries.balanceMismatches());
      found.addAll(chains.verifyAll());
      return ReconciliationReport.of(checkedAt, queries.counts(), totals, found);
    });
  }
}
