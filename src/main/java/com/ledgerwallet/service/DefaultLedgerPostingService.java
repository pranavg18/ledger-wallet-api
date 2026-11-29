package com.ledgerwallet.service;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.EntryHashInput;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.PostingCommand;
import com.ledgerwallet.domain.PostingCommand.Leg;
import com.ledgerwallet.domain.TransactionType;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.repository.Clock;
import com.ledgerwallet.repository.IdGenerator;
import com.ledgerwallet.repository.LedgerRepository;
import com.ledgerwallet.repository.LedgerRepository.ChainHead;
import com.ledgerwallet.repository.WalletRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The posting engine (T3.1): the one writer of ledger transactions, entries and cached balances.
 *
 * <p>It follows ADR-0006 §3 exactly: one lock statement, the checks under the lock in the SRS order
 * (FR-4.3's two before FR-4.4's funds check), then the writes. Every check runs before anything is
 * written, so a business failure leaves the database unchanged and the caller's transaction usable
 * (FR-2.6). See {@link LedgerPostingService#post} for the contract.
 *
 * <p>The application's one {@link LedgerPostingService} bean. Its {@link EntryHasher} is the bean
 * {@code HashChainConfiguration} builds from {@code LEDGER_HMAC_KEY} (T3.4).
 */
@Service
public class DefaultLedgerPostingService implements LedgerPostingService {

  private final WalletRepository wallets;
  private final LedgerRepository ledger;
  private final EntryHasher hasher;
  private final Clock clock;
  private final IdGenerator ids;

  public DefaultLedgerPostingService(
      WalletRepository wallets,
      LedgerRepository ledger,
      EntryHasher hasher,
      Clock clock,
      IdGenerator ids) {
    this.wallets = wallets;
    this.ledger = ledger;
    this.hasher = hasher;
    this.clock = clock;
    this.ids = ids;
  }

  @Override
  public LedgerTransaction post(PostingCommand command) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("post must run inside the caller's transaction");
    }

    // 1. Lock every wallet in one statement, in PostgreSQL's order (ADR-0006 §2, FR-3.3).
    Map<UUID, Wallet> locked = new HashMap<>();
    for (Wallet wallet : wallets.lockForPosting(command.walletIds())) {
      locked.put(wallet.id(), wallet);
    }

    // 2. Check under the lock, in the SRS order; the first failure wins (ADR-0006 §3).
    for (Leg leg : command.legs()) {
      Wallet wallet = locked.get(leg.walletId());
      if (leg.namedByClient() && (wallet == null || wallet.isSystemAccount())) {
        throw new DomainException(
            ErrorCode.WALLET_NOT_FOUND, "No user wallet has the supplied ID.");
      }
      if (wallet == null) {
        throw new IllegalStateException("server-chosen wallet " + leg.walletId() + " is missing");
      }
    }
    for (Leg leg : command.legs()) {
      if (!leg.amount().currency().equals(locked.get(leg.walletId()).currency())) {
        throw new DomainException(
            ErrorCode.CURRENCY_MISMATCH, "The request currency differs from the wallet currency.");
      }
    }
    if (command.reversesTransactionId() != null) {
      // Both FR-4.3 checks, under the lock and before the funds check (ADR-0006 §3, FR-4.4).
      UUID originalId = command.reversesTransactionId();
      if (ledger.findReversalOf(originalId).isPresent()) {
        throw new DomainException(
            ErrorCode.ALREADY_REVERSED, "The transaction already has a reversal.");
      }
      LedgerTransaction original =
          ledger
              .findTransaction(originalId)
              .orElseThrow(
                  () -> new IllegalStateException("original " + originalId + " is missing"));
      if (original.type() == TransactionType.REVERSAL) {
        throw new DomainException(
            ErrorCode.CANNOT_REVERSE_REVERSAL, "The requested transaction is a reversal.");
      }
    }
    List<Wallet> updated = new ArrayList<>();
    for (Leg leg : command.legs()) {
      updated.add(locked.get(leg.walletId()).apply(leg.amount()));
    }

    // 3. Write: seq and HMAC per wallet, then the transaction, entries and balances.
    UUID transactionId = ids.newV7();
    Instant createdAt = clock.now();
    List<Entry> entries = new ArrayList<>();
    for (Leg leg : command.legs()) {
      Optional<ChainHead> head = ledger.findChainHead(leg.walletId());
      long seq = head.map(h -> Math.addExact(h.seq(), 1)).orElse(1L);
      byte[] previous = head.map(ChainHead::hmac).orElseGet(EntryHasher::genesis);
      UUID entryId = ids.newV7();
      EntryHashInput input =
          new EntryHashInput(
              entryId,
              leg.walletId(),
              seq,
              leg.amount().currency().getCurrencyCode(),
              leg.amount().minorUnits(),
              transactionId,
              command.type().name(),
              createdAt,
              command.idempotencyKey(),
              command.description(),
              command.reversesTransactionId());
      entries.add(
          new Entry(
              entryId,
              transactionId,
              leg.walletId(),
              leg.amount(),
              seq,
              hasher.hash(input, previous)));
    }
    LedgerTransaction transaction =
        new LedgerTransaction(
            transactionId,
            command.type(),
            command.description(),
            command.idempotencyKey(),
            command.reversesTransactionId(),
            createdAt,
            entries);
    ledger.insert(transaction);
    for (Wallet wallet : updated) {
      wallets.updateBalance(wallet.id(), wallet.balance().minorUnits());
    }
    return transaction;
  }
}
