package com.ledgerwallet.repository;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.Wallet;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@link WalletRepository} over {@code wallets}, with bound parameters only (ADR-0009, NFR-SEC-6).
 */
@Repository
public class JdbcWalletRepository implements WalletRepository {

  private static final String COLUMNS = "id, user_id, currency, balance_minor, created_at";

  /** The balance read (FR-1.4): one row of {@code wallets} by primary key (NFR-PERF-3). */
  static final String FIND_BY_ID = "SELECT " + COLUMNS + " FROM wallets WHERE id = :id";

  private final JdbcClient jdbc;

  public JdbcWalletRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(Wallet wallet) {
    if (wallet.isSystemAccount()) {
      throw new IllegalArgumentException("use insertSystemAccountIfAbsent for system accounts");
    }
    try {
      jdbc.sql(
              """
              INSERT INTO wallets (id, user_id, currency, balance_minor, created_at)
              VALUES (:id, :userId, :currency, :balance, :createdAt)
              """)
          .param("id", wallet.id())
          .param("userId", wallet.userId())
          .param("currency", wallet.currency().getCurrencyCode())
          .param("balance", wallet.balance().minorUnits())
          .param("createdAt", utc(wallet.createdAt()))
          .update();
    } catch (DuplicateKeyException e) {
      if (PostgresConstraints.is(e, "wallets_user_currency_key")) {
        throw new DomainException(
            ErrorCode.WALLET_ALREADY_EXISTS, "The user already has a wallet in this currency.");
      }
      throw e;
    }
  }

  @Override
  public boolean insertSystemAccountIfAbsent(UUID id, Currency currency, Instant createdAt) {
    return jdbc.sql(
                """
                INSERT INTO wallets (id, user_id, currency, created_at)
                VALUES (:id, :userId, :currency, :createdAt)
                ON CONFLICT DO NOTHING
                """)
            .param("id", id)
            .param("userId", null, Types.OTHER)
            .param("currency", currency.getCurrencyCode())
            .param("createdAt", utc(createdAt))
            .update()
        == 1;
  }

  @Override
  public Optional<Wallet> findById(UUID id) {
    return jdbc.sql(FIND_BY_ID).param("id", id).query((rs, row) -> wallet(rs)).optional();
  }

  @Override
  public Optional<Wallet> findSystemAccount(Currency currency) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM wallets WHERE user_id IS NULL AND currency = :currency")
        .param("currency", currency.getCurrencyCode())
        .query((rs, row) -> wallet(rs))
        .optional();
  }

  @Override
  public List<Wallet> lockForPosting(Set<UUID> walletIds) {
    if (walletIds.isEmpty()) {
      throw new IllegalArgumentException("walletIds must not be empty");
    }
    return jdbc.sql("SELECT " + COLUMNS + " FROM wallets WHERE id IN (:ids) ORDER BY id FOR UPDATE")
        .param("ids", List.copyOf(walletIds))
        .query((rs, row) -> wallet(rs))
        .list();
  }

  @Override
  public void updateBalance(UUID walletId, long balanceMinor) {
    int updated =
        jdbc.sql("UPDATE wallets SET balance_minor = :balance WHERE id = :id")
            .param("balance", balanceMinor)
            .param("id", walletId)
            .update();
    if (updated != 1) {
      throw new IllegalStateException("no wallet " + walletId + " to update");
    }
  }

  private static Wallet wallet(ResultSet rs) throws SQLException {
    return new Wallet(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        new Money(rs.getLong("balance_minor"), Currency.getInstance(rs.getString("currency"))),
        rs.getObject("created_at", OffsetDateTime.class).toInstant());
  }

  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
