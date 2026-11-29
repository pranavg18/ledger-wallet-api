package com.ledgerwallet.service;

import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.PostingCommand;

/**
 * The posting engine: the only writer of ledger transactions, entries and cached balances (FR-1.6,
 * FR-2.8, FR-4.2, ADR-0006 §3).
 *
 * <p>Deposits, transfers and reversals build a {@link PostingCommand}, whose factories have already
 * run the checks that need no rows, and call {@link #post}. Everything else happens here, inside
 * the caller's transaction.
 */
public interface LedgerPostingService {

  /**
   * Writes {@code command} as one ledger transaction.
   *
   * <p>It runs in the transaction the caller opened at READ COMMITTED (ADR-0006 §1, ADR-0007 §3),
   * and never opens or commits one itself. Called outside a transaction, it fails. The steps:
   *
   * <ol>
   *   <li><b>Lock</b> every wallet of the command with {@code WalletRepository.lockForPosting}, one
   *       statement (ADR-0006 §2).
   *   <li><b>Check, under the lock, in this order</b>, and throw the first failure as a {@link
   *       com.ledgerwallet.domain.DomainException} (FR-1.6, FR-2.9, FR-4.3, FR-4.4):
   *       <ol>
   *         <li>{@code WALLET_NOT_FOUND}: a {@linkplain PostingCommand.Leg#namedByClient()
   *             client-named} wallet is missing or is a system account (FR-1.7). A missing
   *             server-chosen wallet is a bug ({@link IllegalStateException}, 500).
   *         <li>{@code CURRENCY_MISMATCH}: a leg's currency differs from its wallet's.
   *         <li>{@code ALREADY_REVERSED}: for a reversal, the original already has one ({@code
   *             LedgerRepository.findReversalOf}).
   *         <li>{@code CANNOT_REVERSE_REVERSAL}: for a reversal, the original is itself a reversal.
   *             The two FR-4.3 checks can't both fail, because a reversal is never reversed.
   *         <li>{@code INSUFFICIENT_FUNDS}: a user wallet would go negative ({@code Wallet.apply};
   *             the transfer's source, or a reversal's recipient who spent the money).
   *       </ol>
   *   <li><b>Write</b>: the time from {@code Clock}, v7 IDs from {@code IdGenerator}; for each leg,
   *       {@code seq} = chain head + 1 and the HMAC from {@code EntryHasher} chained to the head's
   *       HMAC (or genesis); then the transaction and its entries, then every new balance with
   *       overflow-checked arithmetic (ADR-0005 §3, ADR-0008 §3, NFR-INT-4, NFR-SEC-2).
   * </ol>
   *
   * <p>A business failure leaves the database unchanged and the transaction usable, so the caller
   * can roll back to its savepoint and store the response (FR-2.6). A database error is not caught.
   * {@code 40001} and {@code 40P01} reach the caller's retry (FR-3.4, ADR-0006 §4).
   *
   * @return the written transaction, with its entries in leg order
   * @throws com.ledgerwallet.domain.DomainException one of the four codes above
   */
  LedgerTransaction post(PostingCommand command);
}
