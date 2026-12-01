package com.ledgerwallet.service;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.repository.LedgerRepository;
import com.ledgerwallet.repository.WalletRepository;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads one ledger transaction with all its entries (FR-4.7). */
@Service
public class TransactionService {

  /**
   * A transaction and which of its wallets are system funding accounts, which the API marks {@code
   * systemAccount: true} (FR-1.7).
   */
  public record TransactionView(LedgerTransaction transaction, Set<UUID> systemAccountIds) {

    public TransactionView {
      systemAccountIds = Set.copyOf(systemAccountIds);
    }

    /** Returns whether {@code entry} is on a system funding account. */
    public boolean isSystemAccount(Entry entry) {
      return systemAccountIds.contains(entry.walletId());
    }
  }

  private final LedgerRepository ledger;
  private final WalletRepository wallets;

  public TransactionService(LedgerRepository ledger, WalletRepository wallets) {
    this.ledger = ledger;
    this.wallets = wallets;
  }

  /**
   * Returns the transaction with every entry, system-account sides included (FR-4.7, FR-1.7), in
   * one read-only snapshot.
   *
   * @throws DomainException {@code TRANSACTION_NOT_FOUND} (404) for an unknown ID
   */
  @Transactional(readOnly = true)
  public TransactionView getTransaction(UUID transactionId) {
    LedgerTransaction transaction =
        ledger
            .findTransaction(transactionId)
            .orElseThrow(() ->
                new DomainException(
                    ErrorCode.TRANSACTION_NOT_FOUND, "No transaction has the supplied ID."));
    Set<UUID> system = new HashSet<>();
    for (Entry entry : transaction.entries()) {
      wallets
          .findById(entry.walletId())
          .filter(Wallet::isSystemAccount)
          .ifPresent(wallet -> system.add(wallet.id()));
    }
    return new TransactionView(transaction, system);
  }
}
