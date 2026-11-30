package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.TransactionType;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.fakes.FixedClock;
import com.ledgerwallet.fakes.InMemoryLedgerRepository;
import com.ledgerwallet.fakes.InMemoryWalletRepository;
import com.ledgerwallet.fakes.SequentialIdGenerator;
import com.ledgerwallet.service.TransactionService.TransactionView;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Currency;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Deposits and transaction reads against in-memory providers (FR-1.6, FR-4.7, FR-1.7). */
class DepositAndTransactionServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-29T10:00:00.123456Z");

  private final InMemoryWalletRepository wallets = new InMemoryWalletRepository();
  private final InMemoryLedgerRepository ledger = new InMemoryLedgerRepository();
  private final SequentialIdGenerator ids = new SequentialIdGenerator();
  private final DepositService deposits =
      new DepositService(
          wallets,
          new DefaultLedgerPostingService(
              wallets,
              ledger,
              new HmacSha256EntryHasher("unit-test-key".getBytes(StandardCharsets.UTF_8)),
              new FixedClock(NOW),
              ids));
  private final TransactionService transactions = new TransactionService(ledger, wallets);

  private UUID inrSystem;

  @BeforeEach
  void setUp() {
    TransactionSynchronizationManager.setActualTransactionActive(true);
    inrSystem = ids.newV4();
    wallets.insertSystemAccountIfAbsent(inrSystem, Currency.getInstance("INR"), NOW);
    wallets.insertSystemAccountIfAbsent(ids.newV4(), Currency.getInstance("USD"), NOW);
  }

  @AfterEach
  void tearDown() {
    TransactionSynchronizationManager.setActualTransactionActive(false);
  }

  /** FR-1.6: debit the system account, credit the wallet, and mark the system side. */
  @Test
  void depositsIntoAWallet() {
    UUID wallet = userWallet("INR");

    TransactionView view = deposits.deposit(wallet, 10_000, "INR", "Salary", "key-1");

    assertThat(view.transaction().type()).isEqualTo(TransactionType.DEPOSIT);
    assertThat(view.transaction().description()).isEqualTo("Salary");
    assertThat(view.transaction().entries())
        .extracting(Entry::walletId, e -> e.amount().minorUnits(), view::isSystemAccount)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(inrSystem, -10_000L, true),
            org.assertj.core.groups.Tuple.tuple(wallet, 10_000L, false));
    assertThat(wallets.findById(wallet).orElseThrow().balance().minorUnits()).isEqualTo(10_000);
  }

  /** ADR-0010 §2: a code that isn't ISO 4217 is 400, before any wallet lookup. */
  @Test
  void rejectsANonIsoCurrency() {
    assertCode(
        () -> deposits.deposit(UUID.randomUUID(), 1, "ZZZ", null, "k"),
        ErrorCode.VALIDATION_FAILED);
  }

  /** FR-1.6, FR-1.7: unknown wallets and system accounts are 404, before the currency check. */
  @Test
  void unknownWalletsAndSystemAccountsAre404() {
    assertCode(
        () -> deposits.deposit(UUID.randomUUID(), 1, "USD", null, "k"), ErrorCode.WALLET_NOT_FOUND);
    assertCode(
        () -> deposits.deposit(UUID.randomUUID(), 1, "GBP", null, "k"), ErrorCode.WALLET_NOT_FOUND);
    assertCode(() -> deposits.deposit(inrSystem, 1, "INR", null, "k"), ErrorCode.WALLET_NOT_FOUND);
  }

  /** FR-1.6: another supported currency, or a real unsupported one, is CURRENCY_MISMATCH. */
  @Test
  void aCurrencyOtherThanTheWalletsIsAMismatch() {
    UUID wallet = userWallet("INR");

    assertCode(() -> deposits.deposit(wallet, 1, "USD", null, "k"), ErrorCode.CURRENCY_MISMATCH);
    assertCode(() -> deposits.deposit(wallet, 1, "GBP", null, "k"), ErrorCode.CURRENCY_MISMATCH);
    assertThat(wallets.findById(wallet).orElseThrow().balance().minorUnits()).isZero();
  }

  /** FR-4.7, FR-1.7: a transaction reads back with its system side marked; unknown is 404. */
  @Test
  void readsATransactionBack() {
    UUID wallet = userWallet("INR");
    TransactionView posted = deposits.deposit(wallet, 500, "INR", null, "key-2");

    TransactionView read = transactions.getTransaction(posted.transaction().id());

    assertThat(read.transaction()).isEqualTo(posted.transaction());
    assertThat(read.systemAccountIds()).containsExactly(inrSystem);
    assertCode(
        () -> transactions.getTransaction(UUID.randomUUID()), ErrorCode.TRANSACTION_NOT_FOUND);
  }

  private UUID userWallet(String currency) {
    UUID id = ids.newV4();
    wallets.insert(new Wallet(id, ids.newV4(), Money.ofMinor(0, currency), NOW));
    return id;
  }

  private static void assertCode(ThrowingCallable call, ErrorCode code) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.code()).isEqualTo(code));
  }
}
