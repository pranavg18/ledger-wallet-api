package com.ledgerwallet.repository;

import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.domain.EntryHashInput;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The FR-5 reconciliation queries over the V1 schema, with {@code JdbcClient} and bound parameters
 * only (ADR-0009, NFR-SEC-6).
 *
 * <p>Every query is read-only and takes no locks. The caller runs all of them in one read-only
 * REPEATABLE READ transaction, so they see the same snapshot (FR-5.1). Sums are computed in
 * PostgreSQL and read back as {@code long} minor units (ADR-0004).
 */
@Repository
public class JdbcReconciliationQueries implements ReconciliationQueries {

  private final JdbcClient jdbc;

  public JdbcReconciliationQueries(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** FR-5.2, FR-5.6: per currency, debits as a non-negative magnitude, and credits. */
  @Override
  public List<CurrencyTotal> currencyTotals() {
    return jdbc.sql(
            """
            SELECT currency,
                   COALESCE(SUM(-amount_minor) FILTER (WHERE amount_minor < 0), 0) AS debits,
                   COALESCE(SUM(amount_minor) FILTER (WHERE amount_minor > 0), 0) AS credits
            FROM ledger_entries
            GROUP BY currency
            ORDER BY currency
            """)
        .query((rs, row) ->
            new CurrencyTotal(
                rs.getString("currency"), rs.getLong("debits"), rs.getLong("credits")))
        .list();
  }

  /**
   * FR-5.3, NFR-INT-1: one finding per transaction whose entries don't sum to zero in some
   * currency.
   *
   * <p>The check stays per currency, so imbalances that offset across currencies (INR +500 with USD
   * -500) are still found. The contract carries no currency, so a transaction unbalanced in several
   * currencies is reported once, with the signed sum of its first unbalanced currency in code order
   * as {@code actualMinor}.
   */
  @Override
  public List<Discrepancy> unbalancedTransactions() {
    return jdbc.sql(
            """
            SELECT DISTINCT ON (transaction_id) transaction_id, total
            FROM (
                SELECT transaction_id, currency, SUM(amount_minor) AS total
                FROM ledger_entries
                GROUP BY transaction_id, currency
                HAVING SUM(amount_minor) <> 0
            ) unbalanced
            ORDER BY transaction_id, currency
            """)
        .query((rs, row) ->
            Discrepancy.unbalancedTransaction(
                rs.getObject("transaction_id", UUID.class), rs.getLong("total")))
        .list();
  }

  /**
   * FR-5.4, NFR-INT-4: every wallet, system accounts included, whose cached balance differs from
   * the sum of its entries. A wallet with no entries must have a balance of 0.
   */
  @Override
  public List<Discrepancy> balanceMismatches() {
    return jdbc.sql(
            """
            SELECT w.id, COALESCE(e.total, 0) AS entries_total, w.balance_minor
            FROM wallets w
            LEFT JOIN (
                SELECT wallet_id, SUM(amount_minor) AS total
                FROM ledger_entries
                GROUP BY wallet_id
            ) e ON e.wallet_id = w.id
            WHERE w.balance_minor <> COALESCE(e.total, 0)
            ORDER BY w.id
            """)
        .query((rs, row) ->
            Discrepancy.balanceMismatch(
                rs.getObject("id", UUID.class),
                rs.getLong("entries_total"),
                rs.getLong("balance_minor")))
        .list();
  }

  /** FR-5.6: transactions, entries and wallets, system accounts included. */
  @Override
  public LedgerCounts counts() {
    return jdbc.sql(
            """
            SELECT (SELECT COUNT(*) FROM ledger_transactions) AS transactions,
                   (SELECT COUNT(*) FROM ledger_entries) AS entries,
                   (SELECT COUNT(*) FROM wallets) AS wallets
            """)
        .query((rs, row) ->
            new LedgerCounts(
                rs.getLong("transactions"), rs.getLong("entries"), rs.getLong("wallets")))
        .single();
  }

  /** FR-5.5: every wallet, system accounts included, in ID order. */
  @Override
  public List<UUID> walletIds() {
    return jdbc.sql("SELECT id FROM wallets ORDER BY id").query(UUID.class).list();
  }

  /**
   * FR-5.5: the wallet's entries joined to their transactions, in {@code seq} order, with exactly
   * the fields the ADR-0008 §3 HMAC covers.
   */
  @Override
  public List<StoredChainEntry> chainEntries(UUID walletId) {
    return jdbc.sql(CHAIN_SELECT + " WHERE e.wallet_id = :walletId ORDER BY e.seq")
        .param("walletId", walletId)
        .query((rs, row) -> storedChainEntry(rs))
        .list();
  }

  /**
   * FR-5.5, NFR-PERF-2: every chain in one streamed query, in {@code (wallet_id, seq)} order, which
   * the {@code UNIQUE (wallet_id, seq)} index serves. PostgreSQL streams rows in batches of {@value
   * #CHAIN_FETCH_SIZE} because the caller's snapshot transaction is open.
   */
  @Override
  public void forEachChainEntry(Consumer<StoredChainEntry> action) {
    jdbc.sql(CHAIN_SELECT + " ORDER BY e.wallet_id, e.seq")
        .withFetchSize(CHAIN_FETCH_SIZE)
        .query((RowCallbackHandler) rs -> action.accept(storedChainEntry(rs)));
  }

  private static final int CHAIN_FETCH_SIZE = 2_000;

  private static final String CHAIN_SELECT =
      """
      SELECT e.id, e.wallet_id, e.seq, e.currency, e.amount_minor, e.hmac,
             t.id AS transaction_id, t.type, t.created_at, t.idempotency_key,
             t.description, t.reverses_transaction_id
      FROM ledger_entries e
      JOIN ledger_transactions t ON t.id = e.transaction_id
      """;

  private static StoredChainEntry storedChainEntry(ResultSet rs) throws SQLException {
    EntryHashInput input =
        new EntryHashInput(
            rs.getObject("id", UUID.class),
            rs.getObject("wallet_id", UUID.class),
            rs.getLong("seq"),
            rs.getString("currency"),
            rs.getLong("amount_minor"),
            rs.getObject("transaction_id", UUID.class),
            rs.getString("type"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getString("idempotency_key"),
            rs.getString("description"),
            rs.getObject("reverses_transaction_id", UUID.class));
    return new StoredChainEntry(input, rs.getBytes("hmac"));
  }
}
