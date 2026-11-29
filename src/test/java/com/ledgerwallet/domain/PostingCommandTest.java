package com.ledgerwallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What a posting asks for, and the checks that run before the wallet lock (ADR-0006 §3). */
class PostingCommandTest {

  private static final UUID SYSTEM = UUID.randomUUID();
  private static final UUID ALICE = UUID.randomUUID();
  private static final UUID BOB = UUID.randomUUID();

  /** FR-1.6: a deposit debits the system account and credits the client's wallet. */
  @Test
  void depositDebitsTheSystemAccountAndCreditsTheWallet() {
    PostingCommand deposit =
        PostingCommand.deposit(SYSTEM, ALICE, Money.ofMinor(10_000, "INR"), "Top-up", "k1");

    assertThat(deposit.type()).isEqualTo(TransactionType.DEPOSIT);
    assertThat(deposit.legs())
        .containsExactly(
            new PostingCommand.Leg(SYSTEM, Money.ofMinor(-10_000, "INR"), false),
            new PostingCommand.Leg(ALICE, Money.ofMinor(10_000, "INR"), true));
    assertThat(deposit.walletIds()).containsExactlyInAnyOrder(SYSTEM, ALICE);
    assertThat(deposit.reversesTransactionId()).isNull();
  }

  /** FR-2.8: a transfer debits the source and credits the destination, both named by the client. */
  @Test
  void transferDebitsTheSourceAndCreditsTheDestination() {
    PostingCommand transfer =
        PostingCommand.transfer(ALICE, BOB, Money.ofMinor(1_000, "INR"), null, "k2");

    assertThat(transfer.type()).isEqualTo(TransactionType.TRANSFER);
    assertThat(transfer.legs())
        .containsExactly(
            new PostingCommand.Leg(ALICE, Money.ofMinor(-1_000, "INR"), true),
            new PostingCommand.Leg(BOB, Money.ofMinor(1_000, "INR"), true));
  }

  /** FR-2.9: the same wallet on both sides is the first check, before anything is locked. */
  @Test
  void rejectsTransferToTheSameWallet() {
    assertThatThrownBy(
            () -> PostingCommand.transfer(ALICE, ALICE, Money.ofMinor(1, "INR"), null, "k3"))
        .isInstanceOfSatisfying(
            DomainException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.SAME_WALLET));
  }

  /** NFR-SEC-2: the API rejects non-positive amounts, so one reaching here is a bug. */
  @Test
  void rejectsNonPositiveAmounts() {
    assertThatThrownBy(
            () -> PostingCommand.transfer(ALICE, BOB, Money.ofMinor(0, "INR"), null, "k4"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> PostingCommand.deposit(SYSTEM, ALICE, Money.ofMinor(-5, "INR"), null, "k5"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** FR-4.2: a reversal flips every entry's sign on the same wallet and points to the original. */
  @Test
  void reversalFlipsEveryEntryOfTheOriginal() {
    LedgerTransaction original = transfer(ALICE, BOB, 6_000);

    PostingCommand reversal = PostingCommand.reversal(original, "Sent by mistake", "k6");

    assertThat(reversal.type()).isEqualTo(TransactionType.REVERSAL);
    assertThat(reversal.reversesTransactionId()).isEqualTo(original.id());
    assertThat(reversal.description()).isEqualTo("Sent by mistake");
    assertThat(reversal.legs())
        .containsExactly(
            new PostingCommand.Leg(ALICE, Money.ofMinor(6_000, "INR"), false),
            new PostingCommand.Leg(BOB, Money.ofMinor(-6_000, "INR"), false));
  }

  /**
   * FR-4.3, ADR-0006 §3: the factory leaves CANNOT_REVERSE_REVERSAL to the engine, which checks it
   * under the lock before INSUFFICIENT_FUNDS.
   */
  @Test
  void buildsAReversalOfAReversalForTheEngineToReject() {
    LedgerTransaction original = transfer(ALICE, BOB, 100);
    LedgerTransaction reversal = posted(PostingCommand.reversal(original, "Undo", "k7"));

    PostingCommand undo = PostingCommand.reversal(reversal, "Undo the undo", "k8");

    assertThat(undo.reversesTransactionId()).isEqualTo(reversal.id());
    assertThat(undo.legs())
        .extracting(PostingCommand.Leg::amount)
        .containsExactly(Money.ofMinor(-100, "INR"), Money.ofMinor(100, "INR"));
  }

  /** NFR-INT-1: an unbalanced posting can't even be built. */
  @Test
  void rejectsUnbalancedLegs() {
    List<PostingCommand.Leg> legs =
        List.of(
            new PostingCommand.Leg(ALICE, Money.ofMinor(-100, "INR"), true),
            new PostingCommand.Leg(BOB, Money.ofMinor(99, "INR"), true));

    assertThatThrownBy(() -> new PostingCommand(TransactionType.TRANSFER, legs, null, "k9", null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("NFR-INT-1");
  }

  /** ADR-0005: one leg per wallet, so each wallet gets exactly one new seq. */
  @Test
  void rejectsAWalletInTwoLegs() {
    List<PostingCommand.Leg> legs =
        List.of(
            new PostingCommand.Leg(ALICE, Money.ofMinor(-100, "INR"), true),
            new PostingCommand.Leg(ALICE, Money.ofMinor(100, "INR"), true));

    assertThatThrownBy(() -> new PostingCommand(TransactionType.TRANSFER, legs, null, "k10", null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** FR-4.2: only a reversal names an original, and every reversal does. */
  @Test
  void requiresTheOriginalExactlyForReversals() {
    List<PostingCommand.Leg> legs =
        List.of(
            new PostingCommand.Leg(ALICE, Money.ofMinor(-100, "INR"), false),
            new PostingCommand.Leg(BOB, Money.ofMinor(100, "INR"), false));

    assertThatThrownBy(() -> new PostingCommand(TransactionType.REVERSAL, legs, "why", "k11", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new PostingCommand(TransactionType.TRANSFER, legs, null, "k12", UUID.randomUUID()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static LedgerTransaction transfer(UUID from, UUID to, long amount) {
    return posted(PostingCommand.transfer(from, to, Money.ofMinor(amount, "INR"), null, "orig"));
  }

  /** Writes a command the way the posting engine would, with fake seq and HMAC values. */
  static LedgerTransaction posted(PostingCommand command) {
    UUID id = UUID.randomUUID();
    List<Entry> entries =
        command.legs().stream()
            .map(leg ->
                new Entry(UUID.randomUUID(), id, leg.walletId(), leg.amount(), 1, new byte[32]))
            .toList();
    return new LedgerTransaction(
        id,
        command.type(),
        command.description(),
        command.idempotencyKey(),
        command.reversesTransactionId(),
        Instant.parse("2026-11-29T10:15:30.123456Z"),
        entries);
  }
}
