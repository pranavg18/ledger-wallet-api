package com.ledgerwallet.service;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.FieldViolation;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.PostingCommand;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.repository.WalletRepository;
import com.ledgerwallet.service.TransactionService.TransactionView;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Deposits (FR-1.6): one transaction that debits the currency's system funding account and credits
 * the client's wallet.
 *
 * <p>It runs inside the transaction {@code IdempotencyService} opens (ADR-0007 §3), so it opens
 * none itself. The engine refuses to run without one.
 *
 * <p>Not a Spring bean yet, like {@link DefaultLedgerPostingService}: both become beans once T3.4
 * (#95) provides the {@code EntryHasher}, and {@code POST /api/v1/deposits} is added with T3.2's
 * {@code IdempotencyService}.
 */
public class DepositService {

  private final WalletRepository wallets;
  private final LedgerPostingService engine;

  public DepositService(WalletRepository wallets, LedgerPostingService engine) {
    this.wallets = wallets;
    this.engine = engine;
  }

  /**
   * Posts a deposit.
   *
   * <p>Order of errors (ADR-0010 §2, FR-2.9 order): a code that isn't ISO 4217 is 400 {@code
   * VALIDATION_FAILED} on {@code currency}. Then an unknown wallet or a system account is 404, and
   * a real currency other than the wallet's is 422 {@code CURRENCY_MISMATCH}. A real but
   * unsupported currency has no system account, and no wallet can hold it, so it is always 404 or
   * 422.
   *
   * @param amountMinor 1 to 10¹², checked by the API (NFR-SEC-2)
   * @param description optional, up to 255 characters
   * @param idempotencyKey the request's key, stored on the transaction (FR-4.5)
   * @return the posted transaction, with its system-account side marked
   * @throws DomainException {@code VALIDATION_FAILED}, {@code WALLET_NOT_FOUND} or {@code
   *     CURRENCY_MISMATCH}
   */
  public TransactionView deposit(
      UUID walletId,
      long amountMinor,
      String currencyCode,
      String description,
      String idempotencyKey) {
    Currency currency = isoCurrency(currencyCode);
    Optional<Wallet> system = wallets.findSystemAccount(currency);
    if (system.isEmpty()) {
      // Unsupported currency: same answer the engine gives under the lock (wallets never change
      // currency and are never deleted, so no lock is needed here).
      wallets
          .findById(walletId)
          .filter(wallet -> !wallet.isSystemAccount())
          .orElseThrow(() ->
              new DomainException(
                  ErrorCode.WALLET_NOT_FOUND, "No user wallet has the supplied ID."));
      throw new DomainException(
          ErrorCode.CURRENCY_MISMATCH, "The request currency differs from the wallet currency.");
    }
    if (system.get().id().equals(walletId)) {
      // The client named this currency's system account: 404, never a one-wallet posting (FR-1.7).
      throw new DomainException(ErrorCode.WALLET_NOT_FOUND, "No user wallet has the supplied ID.");
    }
    LedgerTransaction posted =
        engine.post(
            PostingCommand.deposit(
                system.get().id(),
                walletId,
                new Money(amountMinor, currency),
                description,
                idempotencyKey));
    return new TransactionView(posted, Set.of(system.get().id()));
  }

  private static Currency isoCurrency(String code) {
    try {
      return Currency.getInstance(code);
    } catch (IllegalArgumentException | NullPointerException e) {
      throw new DomainException(
          ErrorCode.VALIDATION_FAILED,
          "The request has 1 invalid input.",
          List.of(new FieldViolation("currency", "must be an ISO 4217 currency code")));
    }
  }
}
