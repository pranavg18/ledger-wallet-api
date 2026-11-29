package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.EntryHashInput;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.PostingCommand;
import com.ledgerwallet.domain.TransactionType;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.fakes.FixedClock;
import com.ledgerwallet.fakes.InMemoryLedgerRepository;
import com.ledgerwallet.fakes.InMemoryWalletRepository;
import com.ledgerwallet.fakes.SequentialIdGenerator;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The posting engine against in-memory providers: the ADR-0006 §3 check order, nothing written on a
 * rejection, and the FR-4.6 chain (T3.1, TQ-1).
 */
class DefaultLedgerPostingServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-29T10:00:00.123456Z");

  private final InMemoryWalletRepository wallets = new InMemoryWalletRepository();
  private final InMemoryLedgerRepository ledger = new InMemoryLedgerRepository();
  private final EntryHasher hasher =
      new HmacSha256EntryHasher("unit-test-key".getBytes(StandardCharsets.UTF_8));
  private final SequentialIdGenerator ids = new SequentialIdGenerator();
  private final LedgerPostingService engine =
      new DefaultLedgerPostingService(wallets, ledger, hasher, new FixedClock(NOW), ids);

  private UUID system;

  @BeforeEach
  void openTransaction() {
    TransactionSynchronizationManager.setActualTransactionActive(true);
    system = ids.newV4();
    wallets.insertSystemAccountIfAbsent(system, Currency.getInstance("INR"), NOW);
  }

  @AfterEach
  void closeTransaction() {
    TransactionSynchronizationManager.setActualTransactionActive(false);
  }

  /**
   * FR-1.6, NFR-INT-4, BR-2: a deposit credits the wallet and takes the system account negative.
   */
  @Test
  void postsADepositAndUpdatesBothBalances() {
    UUID alice = userWallet(0);

    LedgerTransaction tx = engine.post(deposit(alice, 10_000));

    assertThat(tx.type()).isEqualTo(TransactionType.DEPOSIT);
    assertThat(tx.createdAt()).isEqualTo(NOW);
    assertThat(tx.entries()).extracting(Entry::seq).containsExactly(1L, 1L);
    assertThat(balance(alice)).isEqualTo(10_000);
    assertThat(balance(system)).isEqualTo(-10_000);
    assertThat(ledger.findTransaction(tx.id())).contains(tx);
  }

  /** FR-4.6, ADR-0008 §3: each entry chains to its wallet's previous HMAC, from genesis. */
  @Test
  void chainsEachWalletsEntries() {
    UUID alice = userWallet(0);
    Entry first = entryOn(alice, engine.post(deposit(alice, 500)));
    Entry second = entryOn(alice, engine.post(deposit(alice, 700)));

    assertThat(second.seq()).isEqualTo(2);
    assertThat(first.hmac()).isEqualTo(recompute(first, EntryHasher.genesis()));
    assertThat(second.hmac()).isEqualTo(recompute(second, first.hmac()));
  }

  /** FR-2.8, FR-2.9: a transfer moves money and may spend the whole balance. */
  @Test
  void transfersTheWholeBalance() {
    UUID alice = userWallet(1_000);
    UUID bob = userWallet(0);

    engine.post(PostingCommand.transfer(alice, bob, Money.ofMinor(1_000, "INR"), null, "t1"));

    assertThat(balance(alice)).isZero();
    assertThat(balance(bob)).isEqualTo(1_000);
  }

  /** FR-1.7, FR-2.9: a client naming a system account or an unknown wallet gets 404. */
  @Test
  void clientNamedSystemAccountsAndUnknownWalletsAre404() {
    UUID alice = userWallet(1_000);

    assertCode(
        PostingCommand.transfer(alice, system, Money.ofMinor(1, "INR"), null, "t2"),
        ErrorCode.WALLET_NOT_FOUND);
    assertCode(
        PostingCommand.deposit(system, UUID.randomUUID(), Money.ofMinor(1, "INR"), null, "d1"),
        ErrorCode.WALLET_NOT_FOUND);
  }

  /** FR-2.9: 404 comes before CURRENCY_MISMATCH, which comes before INSUFFICIENT_FUNDS. */
  @Test
  void runsTheChecksInTheSrsOrder() {
    UUID alice = userWallet(10);
    UUID bob = userWallet(0);

    assertCode(
        PostingCommand.transfer(alice, UUID.randomUUID(), Money.ofMinor(999, "USD"), null, "a"),
        ErrorCode.WALLET_NOT_FOUND);
    assertCode(
        PostingCommand.transfer(alice, bob, Money.ofMinor(999, "USD"), null, "b"),
        ErrorCode.CURRENCY_MISMATCH);
    assertCode(
        PostingCommand.transfer(alice, bob, Money.ofMinor(999, "INR"), null, "c"),
        ErrorCode.INSUFFICIENT_FUNDS);
  }

  /** FR-4.3, FR-4.4: ALREADY_REVERSED is checked before the recipient's funds. */
  @Test
  void rejectsASecondReversalBeforeCheckingFunds() {
    UUID alice = userWallet(1_000);
    UUID bob = userWallet(0);
    LedgerTransaction original =
        engine.post(PostingCommand.transfer(alice, bob, Money.ofMinor(600, "INR"), null, "t"));
    engine.post(PostingCommand.reversal(original, "Mistake", "r1"));

    // Bob is back to 0, so a second reversal would also fail the funds check.
    assertThat(balance(bob)).isZero();
    assertCode(PostingCommand.reversal(original, "Again", "r2"), ErrorCode.ALREADY_REVERSED);
  }

  /**
   * FR-4.3, ADR-0006 §3: reversing a reversal is CANNOT_REVERSE_REVERSAL, checked under the lock
   * before the funds check, and writes nothing.
   */
  @Test
  void rejectsReversingAReversalBeforeCheckingFunds() {
    UUID alice = userWallet(600);
    UUID bob = userWallet(0);
    UUID carol = userWallet(0);
    LedgerTransaction original =
        engine.post(PostingCommand.transfer(alice, bob, Money.ofMinor(600, "INR"), null, "t"));
    LedgerTransaction reversal = engine.post(PostingCommand.reversal(original, "Mistake", "r"));
    engine.post(PostingCommand.transfer(alice, carol, Money.ofMinor(600, "INR"), null, "spent"));

    // Alice has spent the money, so undoing the reversal would also fail the funds check.
    assertCode(
        PostingCommand.reversal(reversal, "Undo the undo", "rr"),
        ErrorCode.CANNOT_REVERSE_REVERSAL);
    assertThat(ledger.findReversalOf(reversal.id())).isEmpty();
    assertThat(balance(bob)).isZero();
  }

  /** FR-4.4: a reversal can't take back money the recipient already spent. */
  @Test
  void reversalNeedsTheRecipientsFunds() {
    UUID alice = userWallet(600);
    UUID bob = userWallet(0);
    UUID carol = userWallet(0);
    LedgerTransaction original =
        engine.post(PostingCommand.transfer(alice, bob, Money.ofMinor(600, "INR"), null, "t"));
    engine.post(PostingCommand.transfer(bob, carol, Money.ofMinor(600, "INR"), null, "spent"));

    assertCode(PostingCommand.reversal(original, "Mistake", "r"), ErrorCode.INSUFFICIENT_FUNDS);
  }

  /** NFR-REL-1, FR-2.6: a rejected posting writes nothing, so the caller can still record it. */
  @Test
  void aRejectionWritesNothing() {
    UUID alice = userWallet(100);
    UUID bob = userWallet(0);

    assertCode(
        PostingCommand.transfer(alice, bob, Money.ofMinor(101, "INR"), null, "t"),
        ErrorCode.INSUFFICIENT_FUNDS);

    assertThat(balance(alice)).isEqualTo(100);
    assertThat(balance(bob)).isZero();
    assertThat(ledger.findChainHead(alice)).isEmpty();
  }

  /** A server-chosen wallet that vanished is a bug (500), not a client 404. */
  @Test
  void aMissingServerChosenWalletIsABug() {
    UUID alice = userWallet(0);

    assertThatThrownBy(() ->
            engine.post(
                PostingCommand.deposit(
                    UUID.randomUUID(), alice, Money.ofMinor(1, "INR"), null, "d")))
        .isInstanceOf(IllegalStateException.class);
  }

  /** ADR-0006 §3: the engine never runs on its own transaction. */
  @Test
  void refusesToRunOutsideATransaction() {
    UUID alice = userWallet(0);
    TransactionSynchronizationManager.setActualTransactionActive(false);

    assertThatThrownBy(() -> engine.post(deposit(alice, 1)))
        .isInstanceOf(IllegalStateException.class);
    assertThat(balance(alice)).isZero();
  }

  private PostingCommand deposit(UUID wallet, long amount) {
    return PostingCommand.deposit(
        system, wallet, Money.ofMinor(amount, "INR"), "Top-up", "dep-" + ids.newV4());
  }

  private UUID userWallet(long balance) {
    UUID id = ids.newV4();
    wallets.insert(new Wallet(id, ids.newV4(), Money.ofMinor(balance, "INR"), NOW));
    return id;
  }

  private long balance(UUID wallet) {
    return wallets.findById(wallet).orElseThrow().balance().minorUnits();
  }

  private void assertCode(PostingCommand command, ErrorCode code) {
    assertThatThrownBy(() -> engine.post(command))
        .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.code()).isEqualTo(code));
  }

  private static Entry entryOn(UUID wallet, LedgerTransaction tx) {
    return tx.entries().stream().filter(e -> e.walletId().equals(wallet)).findFirst().orElseThrow();
  }

  private byte[] recompute(Entry entry, byte[] previous) {
    LedgerTransaction tx = ledger.findTransaction(entry.transactionId()).orElseThrow();
    return hasher.hash(
        new EntryHashInput(
            entry.id(),
            entry.walletId(),
            entry.seq(),
            entry.amount().currency().getCurrencyCode(),
            entry.amount().minorUnits(),
            tx.id(),
            tx.type().name(),
            tx.createdAt(),
            tx.idempotencyKey(),
            tx.description(),
            tx.reversesTransactionId()),
        previous);
  }
}
