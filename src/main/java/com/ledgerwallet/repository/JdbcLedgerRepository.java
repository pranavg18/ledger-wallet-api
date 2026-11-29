package com.ledgerwallet.repository;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.TransactionType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@link LedgerRepository} over {@code ledger_transactions} and {@code ledger_entries}, with bound
 * parameters only (ADR-0009, NFR-SEC-6). Inserts and reads only: the tables are append-only
 * (FR-4.1).
 */
@Repository
public class JdbcLedgerRepository implements LedgerRepository {

  private static final String ENTRY_COLUMNS =
      "e.id, e.transaction_id, e.wallet_id, e.currency, e.amount_minor, e.seq, e.hmac";

  private final JdbcClient jdbc;

  public JdbcLedgerRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(LedgerTransaction transaction) {
    try {
      jdbc.sql(
              """
              INSERT INTO ledger_transactions
                  (id, type, description, idempotency_key, reverses_transaction_id, created_at)
              VALUES (:id, :type, :description, :key, :reverses, :createdAt)
              """)
          .param("id", transaction.id())
          .param("type", transaction.type().name())
          .param("description", transaction.description(), Types.VARCHAR)
          .param("key", transaction.idempotencyKey())
          .param("reverses", transaction.reversesTransactionId(), Types.OTHER)
          .param("createdAt", OffsetDateTime.ofInstant(transaction.createdAt(), ZoneOffset.UTC))
          .update();
    } catch (DuplicateKeyException e) {
      if (PostgresConstraints.is(e, "ledger_transactions_reverses_key")) {
        throw new DomainException(
            ErrorCode.ALREADY_REVERSED, "The transaction already has a reversal.");
      }
      throw e;
    }
    for (Entry entry : transaction.entries()) {
      jdbc.sql(
              """
              INSERT INTO ledger_entries
                  (id, transaction_id, wallet_id, currency, amount_minor, seq, hmac)
              VALUES (:id, :transactionId, :walletId, :currency, :amount, :seq, :hmac)
              """)
          .param("id", entry.id())
          .param("transactionId", entry.transactionId())
          .param("walletId", entry.walletId())
          .param("currency", entry.amount().currency().getCurrencyCode())
          .param("amount", entry.amount().minorUnits())
          .param("seq", entry.seq())
          .param("hmac", entry.hmac())
          .update();
    }
  }

  @Override
  public Optional<ChainHead> findChainHead(UUID walletId) {
    return jdbc.sql(
            """
            SELECT seq, hmac FROM ledger_entries
            WHERE wallet_id = :walletId ORDER BY seq DESC LIMIT 1
            """)
        .param("walletId", walletId)
        .query((rs, row) -> new ChainHead(rs.getLong("seq"), rs.getBytes("hmac")))
        .optional();
  }

  @Override
  public Optional<UUID> findReversalOf(UUID transactionId) {
    return jdbc.sql("SELECT id FROM ledger_transactions WHERE reverses_transaction_id = :id")
        .param("id", transactionId)
        .query((rs, row) -> rs.getObject("id", UUID.class))
        .optional();
  }

  @Override
  public Optional<LedgerTransaction> findTransaction(UUID id) {
    record Header(
        TransactionType type,
        String description,
        String key,
        UUID reverses,
        OffsetDateTime createdAt) {}
    Optional<Header> header =
        jdbc.sql(
                """
                SELECT type, description, idempotency_key, reverses_transaction_id, created_at
                FROM ledger_transactions WHERE id = :id
                """)
            .param("id", id)
            .query((rs, row) ->
                new Header(
                    TransactionType.valueOf(rs.getString("type")),
                    rs.getString("description"),
                    rs.getString("idempotency_key"),
                    rs.getObject("reverses_transaction_id", UUID.class),
                    rs.getObject("created_at", OffsetDateTime.class)))
            .optional();
    return header.map(h -> {
      List<Entry> entries =
          jdbc.sql(
                  "SELECT "
                      + ENTRY_COLUMNS
                      + " FROM ledger_entries e WHERE e.transaction_id = :id"
                      + " ORDER BY e.amount_minor, e.id")
              .param("id", id)
              .query((rs, row) -> entry(rs))
              .list();
      return new LedgerTransaction(
          id, h.type(), h.description(), h.key(), h.reverses(), h.createdAt().toInstant(), entries);
    });
  }

  @Override
  public List<StatementEntry> findStatementPage(UUID walletId, long beforeSeq, int limit) {
    return jdbc.sql(
            "SELECT "
                + ENTRY_COLUMNS
                + ", t.created_at FROM ledger_entries e"
                + " JOIN ledger_transactions t ON t.id = e.transaction_id"
                + " WHERE e.wallet_id = :walletId AND e.seq < :beforeSeq"
                + " ORDER BY e.seq DESC LIMIT :limit")
        .param("walletId", walletId)
        .param("beforeSeq", beforeSeq)
        .param("limit", limit)
        .query((rs, row) ->
            new StatementEntry(
                entry(rs), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
        .list();
  }

  private static Entry entry(ResultSet rs) throws SQLException {
    return new Entry(
        rs.getObject("id", UUID.class),
        rs.getObject("transaction_id", UUID.class),
        rs.getObject("wallet_id", UUID.class),
        new Money(rs.getLong("amount_minor"), Currency.getInstance(rs.getString("currency"))),
        rs.getLong("seq"),
        rs.getBytes("hmac"));
  }
}
