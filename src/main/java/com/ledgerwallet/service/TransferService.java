package com.ledgerwallet.service;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.PostingCommand;
import com.ledgerwallet.service.TransactionService.TransactionView;
import java.util.Currency;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Posts a transfer between two client wallets (FR-2.8, FR-2.9). */
@Service
public class TransferService {

  private final LedgerPostingService engine;

  public TransferService(LedgerPostingService engine) {
    this.engine = engine;
  }

  /** Posts one balanced transfer and marks neither side as a system account. */
  public TransactionView transfer(
      UUID sourceWalletId,
      UUID destinationWalletId,
      long amountMinor,
      String currencyCode,
      String description,
      String idempotencyKey) {
    Currency currency;
    try {
      currency = Currency.getInstance(currencyCode);
    } catch (IllegalArgumentException | NullPointerException exception) {
      throw new DomainException(
          ErrorCode.VALIDATION_FAILED,
          "The request has 1 invalid input.",
          List.of(
              new com.ledgerwallet.domain.FieldViolation(
                  "currency", "must be an ISO 4217 currency code")));
    }
    LedgerTransaction posted =
        engine.post(
            PostingCommand.transfer(
                sourceWalletId,
                destinationWalletId,
                new Money(amountMinor, currency),
                description,
                idempotencyKey));
    return new TransactionView(posted, Set.of());
  }
}
