package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.SupportedCurrencies;
import com.ledgerwallet.domain.TransactionType;
import com.ledgerwallet.domain.User;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.fakes.FixedClock;
import com.ledgerwallet.fakes.InMemoryLedgerRepository;
import com.ledgerwallet.fakes.InMemoryUserRepository;
import com.ledgerwallet.fakes.InMemoryWalletRepository;
import com.ledgerwallet.fakes.SequentialIdGenerator;
import com.ledgerwallet.service.WalletService.StatementPage;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Users, wallets, statements and system accounts, against in-memory providers (FR-1, SE-6). */
class UserAndWalletServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-29T10:00:00.123456Z");

  private final InMemoryUserRepository users = new InMemoryUserRepository();
  private final InMemoryWalletRepository walletRepo = new InMemoryWalletRepository();
  private final InMemoryLedgerRepository ledger = new InMemoryLedgerRepository();
  private final SupportedCurrencies currencies = new SupportedCurrencies(List.of("INR", "USD"));
  private final FixedClock clock = new FixedClock(NOW);
  private final SequentialIdGenerator ids = new SequentialIdGenerator();

  private final UserService userService = new UserService(users, clock, ids);
  private final WalletService wallets =
      new WalletService(walletRepo, users, ledger, currencies, clock, ids);

  /** FR-1.1: surrounding whitespace is trimmed, the rest kept as sent. */
  @Test
  void createsAUserWithTheEmailTrimmed() {
    User user = userService.createUser("Asha", "  Asha@Example.test\t");

    assertThat(user.email()).isEqualTo("Asha@Example.test");
    assertThat(user.createdAt()).isEqualTo(NOW);
    assertThat(users.findById(user.id())).contains(user);
  }

  /** FR-1.2, FR-1.3: a new wallet starts at zero in a supported currency. */
  @Test
  void createsAZeroBalanceWallet() {
    User user = userService.createUser("Asha", "asha@example.test");

    Wallet wallet = wallets.createWallet(user.id(), "INR");

    assertThat(wallet.userId()).isEqualTo(user.id());
    assertThat(wallet.balance()).isEqualTo(Money.ofMinor(0, "INR"));
    assertThat(wallets.getWallet(wallet.id())).isEqualTo(wallet);
  }

  /** FR-1.2, ADR-0010 §4: an unsupported currency is a 400, even for an unknown user. */
  @Test
  void checksTheCurrencyBeforeTheUser() {
    assertThatThrownBy(() -> wallets.createWallet(UUID.randomUUID(), "EUR"))
        .isInstanceOfSatisfying(
            DomainException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    assertThatThrownBy(() -> wallets.createWallet(UUID.randomUUID(), "INR"))
        .isInstanceOfSatisfying(
            DomainException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.USER_NOT_FOUND));
  }

  /** FR-1.7: system accounts exist once per currency and are invisible to clients. */
  @Test
  void createsHiddenSystemAccountsOnce() {
    SystemAccountInitializer initializer =
        new SystemAccountInitializer(walletRepo, currencies, clock, ids);
    initializer.afterPropertiesSet();
    initializer.afterPropertiesSet();

    Wallet inr = walletRepo.findSystemAccount(Currency.getInstance("INR")).orElseThrow();
    assertThat(walletRepo.findSystemAccount(Currency.getInstance("USD"))).isPresent();
    assertThat(inr.isSystemAccount()).isTrue();
    assertThatThrownBy(() -> wallets.getWallet(inr.id()))
        .isInstanceOfSatisfying(
            DomainException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.WALLET_NOT_FOUND));
    assertThatThrownBy(() -> wallets.statement(inr.id(), Long.MAX_VALUE, 10))
        .isInstanceOf(DomainException.class);
  }

  /** FR-1.5: newest first, a cursor while more remain, none on the last page. */
  @Test
  void pagesTheStatementNewestFirst() {
    Wallet wallet = wallets.createWallet(userService.createUser("A", "a@x.test").id(), "INR");
    Wallet other = wallets.createWallet(userService.createUser("B", "b@x.test").id(), "INR");
    for (long seq = 1; seq <= 5; seq++) {
      post(wallet.id(), other.id(), seq);
    }

    StatementPage first = wallets.statement(wallet.id(), Long.MAX_VALUE, 2);
    StatementPage second = wallets.statement(wallet.id(), first.nextBeforeSeq().getAsLong(), 2);
    StatementPage last = wallets.statement(wallet.id(), second.nextBeforeSeq().getAsLong(), 2);

    assertThat(first.entries()).extracting(r -> r.entry().seq()).containsExactly(5L, 4L);
    assertThat(second.entries()).extracting(r -> r.entry().seq()).containsExactly(3L, 2L);
    assertThat(last.entries()).extracting(r -> r.entry().seq()).containsExactly(1L);
    assertThat(last.nextBeforeSeq()).isEmpty();
  }

  /** An exactly full last page has no cursor, so clients never fetch an empty page. */
  @Test
  void noCursorWhenTheLastPageIsExactlyFull() {
    Wallet wallet = wallets.createWallet(userService.createUser("A", "a@x.test").id(), "INR");
    Wallet other = wallets.createWallet(userService.createUser("B", "b@x.test").id(), "INR");
    post(wallet.id(), other.id(), 1);
    post(wallet.id(), other.id(), 2);

    assertThat(wallets.statement(wallet.id(), Long.MAX_VALUE, 2).nextBeforeSeq()).isEmpty();
  }

  private void post(UUID to, UUID from, long seq) {
    UUID tx = ids.newV7();
    ledger.insert(
        new LedgerTransaction(
            tx,
            TransactionType.TRANSFER,
            null,
            "k" + seq,
            null,
            NOW,
            List.of(
                new Entry(ids.newV7(), tx, from, Money.ofMinor(-100, "INR"), seq, new byte[32]),
                new Entry(ids.newV7(), tx, to, Money.ofMinor(100, "INR"), seq, new byte[32]))));
  }
}
