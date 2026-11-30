package com.ledgerwallet.service;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.SupportedCurrencies;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.repository.Clock;
import com.ledgerwallet.repository.IdGenerator;
import com.ledgerwallet.repository.LedgerRepository;
import com.ledgerwallet.repository.LedgerRepository.StatementEntry;
import com.ledgerwallet.repository.UserRepository;
import com.ledgerwallet.repository.WalletRepository;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Wallets, balances and statements (FR-1.2 to FR-1.5), with system accounts hidden (FR-1.7). */
@Service
public class WalletService {

  /**
   * One page of a statement, newest first (FR-1.5).
   *
   * @param entries at most the requested number of entries
   * @param nextBeforeSeq the cursor for the next page, empty on the last page
   */
  public record StatementPage(List<StatementLine> entries, OptionalLong nextBeforeSeq) {

    public StatementPage {
      entries = List.copyOf(entries);
    }
  }

  /**
   * One line of a statement: an entry and its transaction's time. A service type, so the API layer
   * never depends on {@code repository} (NFR-MNT-1).
   */
  public record StatementLine(Entry entry, Instant createdAt) {}

  private final WalletRepository wallets;
  private final UserRepository users;
  private final LedgerRepository ledger;
  private final SupportedCurrencies currencies;
  private final Clock clock;
  private final IdGenerator ids;

  public WalletService(
      WalletRepository wallets,
      UserRepository users,
      LedgerRepository ledger,
      SupportedCurrencies currencies,
      Clock clock,
      IdGenerator ids) {
    this.wallets = wallets;
    this.users = users;
    this.ledger = ledger;
    this.currencies = currencies;
    this.clock = clock;
    this.ids = ids;
  }

  /**
   * Creates a zero-balance wallet for an existing user (FR-1.2, FR-1.3). An unsupported currency is
   * checked first, because invalid input is a 400 before any 404 (ADR-0010 §4).
   *
   * @param currencyCode three upper-case letters, checked by the API
   * @throws DomainException {@code VALIDATION_FAILED} on {@code currency}, {@code USER_NOT_FOUND}
   *     or {@code WALLET_ALREADY_EXISTS}
   */
  @Transactional
  public Wallet createWallet(UUID userId, String currencyCode) {
    Currency currency = currencies.require(currencyCode, "currency");
    if (users.findById(userId).isEmpty()) {
      throw new DomainException(ErrorCode.USER_NOT_FOUND, "No user has the supplied ID.");
    }
    Wallet wallet = new Wallet(ids.newV4(), userId, Money.zero(currency), clock.now());
    wallets.insert(wallet);
    return wallet;
  }

  /**
   * Returns a user wallet with its cached balance, which never scans the ledger (FR-1.4,
   * NFR-PERF-3).
   *
   * @throws DomainException {@code WALLET_NOT_FOUND} for an unknown ID or a system account (FR-1.7)
   */
  @Transactional(readOnly = true)
  public Wallet getWallet(UUID walletId) {
    return wallets
        .findById(walletId)
        .filter(wallet -> !wallet.isSystemAccount())
        .orElseThrow(() ->
            new DomainException(ErrorCode.WALLET_NOT_FOUND, "No user wallet has the supplied ID."));
  }

  /**
   * Returns one page of a user wallet's entries, newest first, in one read-only snapshot (FR-1.5).
   *
   * @param beforeSeq the decoded cursor, or {@link Long#MAX_VALUE} for the first page
   * @param limit 1 to 200, checked by the API
   * @throws DomainException {@code WALLET_NOT_FOUND} as for {@link #getWallet}
   */
  @Transactional(readOnly = true)
  public StatementPage statement(UUID walletId, long beforeSeq, int limit) {
    getWallet(walletId);
    List<StatementLine> rows =
        ledger.findStatementPage(walletId, beforeSeq, limit + 1).stream()
            .map((StatementEntry row) -> new StatementLine(row.entry(), row.createdAt()))
            .toList();
    if (rows.size() <= limit) {
      return new StatementPage(rows, OptionalLong.empty());
    }
    List<StatementLine> page = rows.subList(0, limit);
    return new StatementPage(page, OptionalLong.of(page.getLast().entry().seq()));
  }
}
