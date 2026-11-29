package com.ledgerwallet.service;

import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.PostingCommand;
import com.ledgerwallet.service.TransactionService.TransactionView;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Posts a reversal of an immutable ledger transaction (FR-4.2 to FR-4.4). */
@Service
public class ReversalService {

  private final TransactionService transactions;
  private final LedgerPostingService engine;

  public ReversalService(TransactionService transactions, LedgerPostingService engine) {
    this.transactions = transactions;
    this.engine = engine;
  }

  /**
   * Reads the original, then posts its mirrored legs; the engine checks replay and funds under
   * lock.
   */
  public TransactionView reverse(UUID originalId, String reason, String idempotencyKey) {
    TransactionView original = transactions.getTransaction(originalId);
    LedgerTransaction posted =
        engine.post(PostingCommand.reversal(original.transaction(), reason, idempotencyKey));
    return new TransactionView(posted, original.systemAccountIds());
  }
}
