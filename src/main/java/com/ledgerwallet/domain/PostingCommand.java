package com.ledgerwallet.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * What a use-case service asks the posting engine to write: one balanced ledger transaction
 * (ADR-0006 §3).
 *
 * <p>Build one with {@link #deposit}, {@link #transfer} or {@link #reversal}. Each factory runs the
 * checks that need no database rows, which ADR-0006 §3 step 1 places before the wallet lock: {@code
 * SAME_WALLET} for a transfer (FR-2.9 checks it first) and {@code CANNOT_REVERSE_REVERSAL} for a
 * reversal (FR-4.3; a transaction's type never changes, so the lock adds nothing). The checks that
 * need rows run in {@code LedgerPostingService}, under the lock.
 *
 * <p>The canonical constructor only rejects programming errors, with {@link
 * IllegalArgumentException}: fewer than two legs, a wallet twice, a zero amount, unbalanced legs
 * (NFR-INT-1), or {@code reversesTransactionId} not matching the type.
 *
 * @param type the transaction type to write
 * @param legs one per wallet, in posting order; at least two, each wallet once; copied
 * @param description the client's description or the reversal reason, or {@code null}
 * @param idempotencyKey the request's key, stored on the transaction (FR-4.5)
 * @param reversesTransactionId the original, for a {@code REVERSAL} only
 */
public record PostingCommand(
    TransactionType type,
    List<Leg> legs,
    String description,
    String idempotencyKey,
    UUID reversesTransactionId) {

  /**
   * One signed amount for one wallet.
   *
   * @param walletId the wallet to post to
   * @param amount signed and never zero; its currency is the one the request named, which the
   *     engine compares with the wallet's ({@code CURRENCY_MISMATCH})
   * @param namedByClient true if the client sent this wallet ID. The engine then gives 404 {@code
   *     WALLET_NOT_FOUND} when it doesn't exist or is a system account (FR-1.7, FR-2.9). False for
   *     wallets the server chose, i.e. the system account of a deposit and every wallet of a
   *     reversal; one of those missing is a bug (500).
   */
  public record Leg(UUID walletId, Money amount, boolean namedByClient) {

    public Leg {
      Objects.requireNonNull(walletId, "walletId");
      Objects.requireNonNull(amount, "amount");
      if (amount.minorUnits() == 0) {
        throw new IllegalArgumentException("a leg's amount must not be zero (TBD-2)");
      }
    }
  }

  public PostingCommand {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    legs = List.copyOf(Objects.requireNonNull(legs, "legs"));
    if ((type == TransactionType.REVERSAL) != (reversesTransactionId != null)) {
      throw new IllegalArgumentException(
          "reversesTransactionId must be set exactly when the type is REVERSAL");
    }
    if (legs.size() < 2) {
      throw new IllegalArgumentException("a posting has at least two legs");
    }
    Set<UUID> wallets = new HashSet<>();
    for (Leg leg : legs) {
      if (!wallets.add(leg.walletId())) {
        throw new IllegalArgumentException("each wallet may appear in only one leg");
      }
    }
    BalancingRule.requireBalanced(legs.stream().map(Leg::amount).toList());
  }

  /** Returns every wallet the engine must lock, in no particular order (ADR-0006 §2). */
  public Set<UUID> walletIds() {
    Set<UUID> ids = new HashSet<>();
    legs.forEach(leg -> ids.add(leg.walletId()));
    return Set.copyOf(ids);
  }

  /**
   * A deposit (FR-1.6): the currency's system account is debited and the wallet credited.
   *
   * @param systemAccountId the system funding account of {@code amount}'s currency (FR-1.7)
   * @param walletId the wallet the client named
   * @param amount positive, in the currency the client named
   * @param description optional, up to 255 characters (checked by the API)
   * @param idempotencyKey the request's key
   * @throws IllegalArgumentException if {@code amount} isn't positive, which the API rejects first
   *     (NFR-SEC-2)
   */
  public static PostingCommand deposit(
      UUID systemAccountId,
      UUID walletId,
      Money amount,
      String description,
      String idempotencyKey) {
    requirePositive(amount);
    return new PostingCommand(
        TransactionType.DEPOSIT,
        List.of(new Leg(systemAccountId, amount.negate(), false), new Leg(walletId, amount, true)),
        description,
        idempotencyKey,
        null);
  }

  /**
   * A transfer (FR-2.8): the source is debited and the destination credited.
   *
   * @param sourceWalletId the wallet the money leaves
   * @param destinationWalletId the wallet the money enters
   * @param amount positive, in the currency the client named
   * @param description optional, up to 255 characters (checked by the API)
   * @param idempotencyKey the request's key
   * @throws DomainException {@link ErrorCode#SAME_WALLET} if the two IDs are equal, the first
   *     FR-2.9 check
   * @throws IllegalArgumentException if {@code amount} isn't positive (NFR-SEC-2)
   */
  public static PostingCommand transfer(
      UUID sourceWalletId,
      UUID destinationWalletId,
      Money amount,
      String description,
      String idempotencyKey) {
    Objects.requireNonNull(sourceWalletId, "sourceWalletId");
    if (sourceWalletId.equals(destinationWalletId)) {
      throw new DomainException(
          ErrorCode.SAME_WALLET, "The source and destination wallet IDs must differ.");
    }
    requirePositive(amount);
    return new PostingCommand(
        TransactionType.TRANSFER,
        List.of(
            new Leg(sourceWalletId, amount.negate(), true),
            new Leg(destinationWalletId, amount, true)),
        description,
        idempotencyKey,
        null);
  }

  /**
   * A reversal (FR-4.2): every entry of {@code original} with its sign flipped, on the same wallet.
   *
   * <p>The caller reads {@code original} first, without a lock, because entries never change
   * (ADR-0006 §2); an unknown ID is its {@code TRANSACTION_NOT_FOUND}. Whether the original is
   * already reversed can only be decided under the lock, so the engine checks that ({@code
   * ALREADY_REVERSED}, FR-4.3).
   *
   * @param original the transaction to reverse, with all its entries
   * @param reason required, 1 to 255 characters (checked by the API)
   * @param idempotencyKey the request's key
   * @throws DomainException {@link ErrorCode#CANNOT_REVERSE_REVERSAL} if {@code original} is itself
   *     a reversal (FR-4.3)
   */
  public static PostingCommand reversal(
      LedgerTransaction original, String reason, String idempotencyKey) {
    Objects.requireNonNull(original, "original");
    Objects.requireNonNull(reason, "reason");
    if (original.type() == TransactionType.REVERSAL) {
      throw new DomainException(
          ErrorCode.CANNOT_REVERSE_REVERSAL, "The requested transaction is a reversal.");
    }
    List<Leg> legs =
        original.entries().stream()
            .map(entry -> new Leg(entry.walletId(), entry.amount().negate(), false))
            .toList();
    return new PostingCommand(
        TransactionType.REVERSAL, legs, reason, idempotencyKey, original.id());
  }

  private static void requirePositive(Money amount) {
    Objects.requireNonNull(amount, "amount");
    if (!amount.isPositive()) {
      throw new IllegalArgumentException("amount must be positive (NFR-SEC-2)");
    }
  }
}
