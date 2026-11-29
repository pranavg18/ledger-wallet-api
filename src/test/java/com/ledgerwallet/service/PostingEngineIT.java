package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.PostingCommand;
import com.ledgerwallet.domain.User;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.repository.Clock;
import com.ledgerwallet.repository.IdGenerator;
import com.ledgerwallet.repository.LedgerRepository;
import com.ledgerwallet.repository.ReconciliationQueries;
import com.ledgerwallet.repository.UserRepository;
import com.ledgerwallet.repository.WalletRepository;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The posting engine against the real V1 schema as {@code ledger_app}: the hash chain round trip,
 * atomic writes, and the lock order under concurrency (T3.1, ADR-0006, ADR-0008, NFR-DB-3).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
class PostingEngineIT {

  private static final EntryHasher HASHER =
      new HmacSha256EntryHasher("posting-engine-it-key".getBytes(StandardCharsets.UTF_8));

  @Autowired WalletRepository wallets;
  @Autowired UserRepository users;
  @Autowired LedgerRepository ledger;
  @Autowired ReconciliationQueries queries;
  @Autowired Clock clock;
  @Autowired IdGenerator ids;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcClient jdbc;

  private LedgerPostingService engine;
  private UUID system;

  @BeforeEach
  void setUp() {
    engine = new DefaultLedgerPostingService(wallets, ledger, HASHER, clock, ids);
    system = wallets.findSystemAccount(Currency.getInstance("USD")).orElseThrow().id();
  }

  /**
   * FR-4.6, ADR-0008 §4: what the engine writes, the chain walk reads back and verifies, for user
   * wallets and the system account alike. Pins the writer and the reader to the same field mapping
   * (Pranav's #98 review).
   */
  @Test
  void theChainWalkVerifiesWhatTheEngineWrote() {
    UUID alice = userWallet();
    UUID bob = userWallet();
    post(deposit(alice, 10_000));
    post(deposit(bob, 5_000));
    LedgerTransaction transfer = post(transfer(alice, bob, 1_500, "Rent"));
    post(PostingCommand.reversal(transfer, "Sent twice", key()));

    HashChainService chain = new HmacHashChainService(queries, HASHER);
    for (UUID wallet : List.of(alice, bob, system)) {
      assertThat(chain.verify(wallet)).as("chain of %s", wallet).isEmpty();
    }
    // The check can fail: under a different key every one of Alice's three entries breaks.
    HashChainService wrongKey =
        new HmacHashChainService(
            queries, new HmacSha256EntryHasher("another-key".getBytes(StandardCharsets.UTF_8)));
    assertThat(wrongKey.verify(alice)).hasSize(3);
  }

  /** NFR-INT-1, NFR-INT-4: transactions balance, and every cached balance equals its entries. */
  @Test
  void balancesMatchTheirEntries() {
    UUID alice = userWallet();
    UUID bob = userWallet();
    List<UUID> posted = new ArrayList<>();
    posted.add(post(deposit(alice, 2_000)).id());
    posted.add(post(transfer(alice, bob, 750, null)).id());
    posted.add(post(transfer(bob, alice, 250, null)).id());

    assertThat(balance(alice)).isEqualTo(1_500).isEqualTo(sumOfEntries(alice));
    assertThat(balance(bob)).isEqualTo(500).isEqualTo(sumOfEntries(bob));
    assertThat(queries.unbalancedTransactions())
        .extracting(Discrepancy::id)
        .doesNotContainAnyElementsOf(posted.stream().map(UUID::toString).toList());
    assertThat(queries.balanceMismatches())
        .extracting(Discrepancy::id)
        .doesNotContain(alice.toString(), bob.toString(), system.toString());
  }

  /** NFR-REL-1: when the caller's transaction fails, entries and balances roll back together. */
  @Test
  void rollsBackEverythingWithTheCallersTransaction() {
    UUID alice = userWallet();

    assertThatThrownBy(() ->
            transactions.executeWithoutResult(status -> {
              engine.post(deposit(alice, 900));
              throw new IllegalStateException("simulated failure after posting");
            }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(balance(alice)).isZero();
    assertThat(ledger.findChainHead(alice)).isEmpty();
  }

  /** FR-2.6: a business rejection leaves the transaction usable for what the caller does next. */
  @Test
  void aRejectionLeavesTheTransactionUsable() {
    UUID alice = userWallet();
    UUID bob = userWallet();

    transactions.executeWithoutResult(status -> {
      assertThatThrownBy(() -> engine.post(transfer(alice, bob, 1, null)))
          .isInstanceOfSatisfying(
              DomainException.class,
              e -> assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS));
      engine.post(deposit(alice, 300));
    });

    assertThat(balance(alice)).isEqualTo(300);
  }

  /**
   * FR-3.3, NFR-CON-1: transfers in opposite directions between the same wallets run at the same
   * time without a deadlock, and no money is created or lost.
   */
  @Test
  void oppositeTransfersDontDeadlock() throws InterruptedException {
    UUID alice = userWallet();
    UUID bob = userWallet();
    post(deposit(alice, 100_000));
    post(deposit(bob, 100_000));
    List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(4);
    for (int worker = 0; worker < 4; worker++) {
      boolean forward = worker % 2 == 0;
      pool.submit(() -> {
        try {
          start.await();
          for (int i = 0; i < 25; i++) {
            post(forward ? transfer(alice, bob, 10, null) : transfer(bob, alice, 10, null));
          }
        } catch (Throwable t) {
          failures.add(t);
        }
      });
    }
    start.countDown();
    pool.shutdown();
    assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();

    assertThat(failures).isEmpty();
    assertThat(balance(alice) + balance(bob)).isEqualTo(200_000);
    assertThat(balance(alice)).isEqualTo(100_000).isEqualTo(sumOfEntries(alice));
    assertThat(ledger.findChainHead(alice).orElseThrow().seq()).isEqualTo(101);
    assertThat(new HmacHashChainService(queries, HASHER).verify(alice)).isEmpty();
  }

  private LedgerTransaction post(PostingCommand command) {
    return transactions.execute(status -> engine.post(command));
  }

  private PostingCommand deposit(UUID wallet, long amount) {
    return PostingCommand.deposit(system, wallet, Money.ofMinor(amount, "USD"), "Top-up", key());
  }

  private PostingCommand transfer(UUID from, UUID to, long amount, String description) {
    return PostingCommand.transfer(from, to, Money.ofMinor(amount, "USD"), description, key());
  }

  private UUID userWallet() {
    User user = new User(ids.newV4(), "Test", UUID.randomUUID() + "@example.test", clock.now());
    users.insert(user);
    Wallet wallet = new Wallet(ids.newV4(), user.id(), Money.ofMinor(0, "USD"), clock.now());
    wallets.insert(wallet);
    return wallet.id();
  }

  private long balance(UUID wallet) {
    return wallets.findById(wallet).orElseThrow().balance().minorUnits();
  }

  private long sumOfEntries(UUID wallet) {
    return jdbc.sql(
            "SELECT COALESCE(SUM(amount_minor), 0) FROM ledger_entries WHERE wallet_id = :id")
        .param("id", wallet)
        .query(Long.class)
        .single();
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }
}
