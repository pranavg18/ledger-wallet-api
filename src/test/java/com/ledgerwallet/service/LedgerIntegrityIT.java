package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.PostingCommand;
import com.ledgerwallet.domain.TransactionType;
import com.ledgerwallet.repository.Clock;
import com.ledgerwallet.repository.ReconciliationQueries;
import com.ledgerwallet.repository.WalletRepository;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * T3.14: a seeded random mix of deposits, transfers and reversals, rejected ones included, run
 * through the real posting engine against a reference model (NFR-INT-1, NFR-INT-4, NFR-INT-5, BR-1,
 * BR-2, FR-2.9, FR-4.3, FR-4.4, FR-4.6).
 *
 * <p>Before each step the model predicts the outcome: success, or exactly which rejection. After
 * each step every wallet's cached balance must equal the model's, and every 100 steps a full FR-5
 * reconciliation must be BALANCED: every currency and transaction sums to zero, every balance
 * equals its entries, and every hash chain verifies. Rejected steps must change nothing.
 *
 * <p>Runs in its own Spring context and database (the property below appears nowhere else), so the
 * whole-ledger checks see only this test's data. The seed is fixed for repeatable CI runs; set
 * {@code -Dledger.integrity.seed=...} to explore other sequences.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "ledger.test-database=ledger-integrity")
class LedgerIntegrityIT {

  private static final long SEED = Long.getLong("ledger.integrity.seed", 20261129L);
  private static final int STEPS = 400;
  private static final int USER_WALLETS = 6;
  private static final Currency INR = Currency.getInstance("INR");

  @Autowired UserService users;
  @Autowired WalletService walletService;
  @Autowired WalletRepository wallets;
  @Autowired DepositService deposits;
  @Autowired LedgerPostingService engine;
  @Autowired ReconciliationQueries queries;
  @Autowired EntryHasher hasher;
  @Autowired Clock clock;
  @Autowired PlatformTransactionManager transactionManager;

  /** The model: expected balances, and every posted transaction with whether it's reversed. */
  private final Map<UUID, Long> balances = new HashMap<>();

  private final List<LedgerTransaction> posted = new ArrayList<>();
  private final Set<UUID> reversed = new HashSet<>();
  private final Random random = new Random(SEED);

  /**
   * NFR-INT-1, NFR-INT-4, NFR-INT-5, BR-1, BR-2: whatever the sequence, the ledger always balances,
   * cached balances always equal their entries, no user wallet goes negative, every rejection is
   * the one the SRS order predicts and leaves no trace, and reconciliation stays BALANCED.
   */
  @Test
  void aRandomSequenceKeepsTheLedgerConsistent() {
    TransactionTemplate transactions = new TransactionTemplate(transactionManager);
    UUID system = wallets.findSystemAccount(INR).orElseThrow().id();
    balances.put(system, 0L);
    List<UUID> userWallets = new ArrayList<>();
    for (int i = 0; i < USER_WALLETS; i++) {
      UUID owner = users.createUser("Integrity " + i, UUID.randomUUID() + "@example.test").id();
      UUID wallet = walletService.createWallet(owner, "INR").id();
      userWallets.add(wallet);
      balances.put(wallet, 0L);
    }
    ReconciliationService reconciliation =
        new ReconciliationService(
            queries,
            new HmacHashChainService(queries, hasher),
            transactionManager,
            (Supplier<java.time.Instant>) clock::now);
    Map<String, Integer> outcomes = new HashMap<>();

    for (int step = 1; step <= STEPS; step++) {
      int kind = random.nextInt(10);
      String label;
      ErrorCode expected;
      Supplier<LedgerTransaction> action;
      if (kind < 3 || posted.isEmpty()) {
        UUID wallet = pick(userWallets);
        long amount = 1 + random.nextInt(5_000);
        label = "deposit " + amount;
        expected = null;
        action = () -> deposits.deposit(wallet, amount, "INR", null, key()).transaction();
      } else if (kind < 8) {
        UUID source = pick(userWallets);
        UUID destination = pick(userWallets);
        while (destination.equals(source)) {
          destination = pick(userWallets);
        }
        long amount = 1 + random.nextInt(4_000);
        label = "transfer " + amount;
        expected = balances.get(source) >= amount ? null : ErrorCode.INSUFFICIENT_FUNDS;
        PostingCommand command =
            PostingCommand.transfer(source, destination, new Money(amount, INR), null, key());
        action = () -> engine.post(command);
      } else {
        LedgerTransaction original = posted.get(random.nextInt(posted.size()));
        label = "reversal of " + original.type();
        expected = expectedReversalOutcome(original, system);
        PostingCommand command = PostingCommand.reversal(original, "Integrity check", key());
        action = () -> engine.post(command);
      }

      Map<UUID, Long> before = Map.copyOf(balances);
      ErrorCode actual = null;
      LedgerTransaction result = null;
      try {
        result = transactions.execute(status -> action.get());
      } catch (DomainException e) {
        actual = e.code();
      }
      String where = "seed " + SEED + ", step " + step + " (" + label + ")";
      assertThat(actual).as("outcome at %s", where).isEqualTo(expected);
      outcomes.merge(actual == null ? "SUCCESS" : actual.name(), 1, Integer::sum);
      if (result != null) {
        apply(result);
      } else {
        assertThat(balances).as("model unchanged by a rejection at %s", where).isEqualTo(before);
      }
      for (Map.Entry<UUID, Long> wallet : balances.entrySet()) {
        long stored = wallets.findById(wallet.getKey()).orElseThrow().balance().minorUnits();
        if (stored != wallet.getValue()) {
          fail(
              "wallet %s has %d, expected %d, at %s",
              wallet.getKey(), stored, wallet.getValue(), where);
        }
      }
      if (step % 100 == 0) {
        var report = reconciliation.reconcile();
        assertThat(report.discrepancies()).as("reconciliation at %s", where).isEmpty();
      }
    }

    // The sequence really exercised every path, not just the happy one.
    assertThat(outcomes)
        .containsKeys(
            "SUCCESS",
            ErrorCode.INSUFFICIENT_FUNDS.name(),
            ErrorCode.ALREADY_REVERSED.name(),
            ErrorCode.CANNOT_REVERSE_REVERSAL.name());
    assertThat(queries.counts().transactions()).isEqualTo(posted.size());
    assertThat(balances.get(system))
        .as("the system account holds minus everything deposited")
        .isEqualTo(-userWallets.stream().mapToLong(balances::get).sum());
  }

  /** FR-4.3 then FR-4.4, in the engine's order: reversed, a reversal, then the funds check. */
  private ErrorCode expectedReversalOutcome(LedgerTransaction original, UUID system) {
    if (reversed.contains(original.id())) {
      return ErrorCode.ALREADY_REVERSED;
    }
    if (original.type() == TransactionType.REVERSAL) {
      return ErrorCode.CANNOT_REVERSE_REVERSAL;
    }
    for (Entry entry : original.entries()) {
      boolean userWallet = !entry.walletId().equals(system);
      if (userWallet && balances.get(entry.walletId()) - entry.amount().minorUnits() < 0) {
        return ErrorCode.INSUFFICIENT_FUNDS;
      }
    }
    return null;
  }

  private void apply(LedgerTransaction transaction) {
    for (Entry entry : transaction.entries()) {
      balances.merge(entry.walletId(), entry.amount().minorUnits(), Math::addExact);
    }
    if (transaction.reversesTransactionId() != null) {
      reversed.add(transaction.reversesTransactionId());
    }
    posted.add(transaction);
  }

  private UUID pick(List<UUID> list) {
    return list.get(random.nextInt(list.size()));
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }
}
