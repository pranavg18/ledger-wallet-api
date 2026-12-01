package com.ledgerwallet.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.TransactionType;
import com.ledgerwallet.domain.User;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.repository.LedgerRepository.ChainHead;
import com.ledgerwallet.repository.LedgerRepository.StatementEntry;
import java.time.Instant;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The JDBC repositories against the real V1 schema, connected as {@code ledger_app} (ADR-0009,
 * NFR-DB-3, FR-1, FR-4.5).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
class JdbcRepositoriesIT {

  private static final Instant AT = Instant.parse("2026-11-29T10:15:30.123456Z");

  @Autowired UserRepository users;
  @Autowired WalletRepository wallets;
  @Autowired LedgerRepository ledger;
  @Autowired IdGenerator ids;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcClient jdbc;

  /** FR-1.1: a user reads back exactly, and the same email in another case is a 409. */
  @Test
  void usersAreUniqueByEmailIgnoringCase() {
    String email = UUID.randomUUID() + "@Example.test";
    User user = new User(ids.newV4(), "Asha", email, AT);
    users.insert(user);

    assertThat(users.findById(user.id())).contains(user);
    assertThatThrownBy(() -> users.insert(new User(ids.newV4(), "Other", email.toLowerCase(), AT)))
        .isInstanceOfSatisfying(
            DomainException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS));
  }

  /** FR-1.2, FR-1.3: a wallet starts at zero, and a second one in the currency is a 409. */
  @Test
  void walletsAreUniquePerUserAndCurrency() {
    UUID owner = user();
    Wallet wallet = new Wallet(ids.newV4(), owner, Money.ofMinor(0, "USD"), AT);
    wallets.insert(wallet);

    assertThat(wallets.findById(wallet.id())).contains(wallet);
    assertThatThrownBy(
            () -> wallets.insert(new Wallet(ids.newV4(), owner, Money.ofMinor(0, "USD"), AT)))
        .isInstanceOfSatisfying(
            DomainException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.WALLET_ALREADY_EXISTS));
  }

  /**
   * NFR-PERF-3, FR-1.4: the balance read is an index lookup of one {@code wallets} row by its id,
   * and never reads {@code ledger_entries} or {@code ledger_transactions}, so its cost doesn't grow
   * with the ledger. With only a few rows the planner would scan the table's one page, so the test
   * turns sequential scans off for its transaction: the plan then shows the index that serves the
   * lookup. Either unique index that leads with {@code id} will do, so the test doesn't name one.
   */
  @Test
  void theBalanceReadIsAnIndexLookupThatNeverReadsTheLedger() {
    Wallet wallet = wallet("USD");

    String plan =
        transactions.execute(status -> {
          jdbc.sql("SET LOCAL enable_seqscan = off").update();
          return jdbc.sql("EXPLAIN (FORMAT JSON) " + JdbcWalletRepository.FIND_BY_ID)
              .param("id", wallet.id())
              .query(String.class)
              .single();
        });

    assertThat(plan)
        .contains("\"Node Type\": \"Index Scan\"")
        .contains("\"Relation Name\": \"wallets\"")
        .contains("\"Index Cond\": \"(id = ")
        .contains("\"Plan Rows\": 1,")
        .doesNotContain("ledger_entries")
        .doesNotContain("ledger_transactions");
  }

  /**
   * FR-1.7: startup created one system account per supported currency, and repeating is a no-op.
   */
  @Test
  void systemAccountsExistOncePerSupportedCurrency() {
    for (String code : new String[] {"INR", "USD", "EUR"}) {
      Wallet system = wallets.findSystemAccount(Currency.getInstance(code)).orElseThrow();
      assertThat(system.isSystemAccount()).isTrue();
      assertThat(system.currency().getCurrencyCode()).isEqualTo(code);
    }
    Wallet inr = wallets.findSystemAccount(Currency.getInstance("INR")).orElseThrow();

    assertThat(wallets.insertSystemAccountIfAbsent(ids.newV4(), Currency.getInstance("INR"), AT))
        .isFalse();
    assertThat(wallets.findSystemAccount(Currency.getInstance("INR"))).contains(inr);
  }

  /**
   * TQ-8 regression: a system account in a code the JVM doesn't know (other ITs create {@code Q*}
   * ones in this shared database) must not break the lookup of a supported currency's account.
   */
  @Test
  void unknownCurrencySystemAccountsDontBreakTheLookup() {
    jdbc.sql(
            "INSERT INTO wallets (id, user_id, currency, created_at)"
                + " VALUES (:id, NULL, 'QZZ', now()) ON CONFLICT DO NOTHING")
        .param("id", ids.newV4())
        .update();

    assertThat(wallets.findSystemAccount(Currency.getInstance("EUR"))).isPresent();
  }

  /** ADR-0006 §2: one statement locks every wallet, in PostgreSQL's order; then balances update. */
  @Test
  void locksWalletsAndUpdatesTheirBalances() {
    Wallet a = wallet("INR");
    Wallet b = wallet("INR");
    UUID unknown = UUID.randomUUID();

    List<Wallet> locked =
        transactions.execute(status -> {
          List<Wallet> rows = wallets.lockForPosting(Set.of(a.id(), b.id(), unknown));
          wallets.updateBalance(a.id(), 250);
          return rows;
        });

    assertThat(locked).extracting(Wallet::id).containsExactlyInAnyOrder(a.id(), b.id());
    assertThat(locked.get(0).id().toString()).isLessThan(locked.get(1).id().toString());
    assertThat(wallets.findById(a.id()).orElseThrow().balance().minorUnits()).isEqualTo(250);
  }

  /**
   * FR-4.5: a transaction (type, UTC time, description, idempotency key) and its entries
   * (transaction, wallet, signed amount, currency) read back field for field.
   */
  @Test
  void transactionsReadBackExactly() {
    Wallet a = wallet("EUR");
    Wallet b = wallet("EUR");
    LedgerTransaction tx = transfer(a, b, 700, 1);
    ledger.insert(tx);

    LedgerTransaction read = ledger.findTransaction(tx.id()).orElseThrow();
    assertThat(read.type()).isEqualTo(TransactionType.TRANSFER);
    assertThat(read.createdAt()).isEqualTo(AT);
    assertThat(read.description()).isEqualTo("Rent");
    assertThat(read.idempotencyKey()).isEqualTo("key-" + tx.id());
    assertThat(read.entries()).containsExactlyInAnyOrderElementsOf(tx.entries());
    assertThat(read.entries().getFirst().amount().minorUnits()).isNegative();
    assertThat(ledger.findTransaction(UUID.randomUUID())).isEmpty();
  }

  /** ADR-0005 §3: the chain head is the highest seq and its stored HMAC; none for a new wallet. */
  @Test
  void findsTheChainHead() {
    Wallet a = wallet("INR");
    Wallet b = wallet("INR");
    assertThat(ledger.findChainHead(a.id())).isEmpty();

    ledger.insert(transfer(a, b, 100, 1));
    LedgerTransaction second = transfer(a, b, 50, 2);
    ledger.insert(second);

    byte[] hmac = second.entries().getFirst().hmac();
    assertThat(ledger.findChainHead(a.id())).contains(new ChainHead(2, hmac));
  }

  /** FR-4.3: the reversal is found, and a second one fails on the named constraint. */
  @Test
  void aTransactionIsReversedAtMostOnce() {
    Wallet a = wallet("INR");
    Wallet b = wallet("INR");
    LedgerTransaction original = transfer(a, b, 100, 1);
    ledger.insert(original);
    assertThat(ledger.findReversalOf(original.id())).isEmpty();

    LedgerTransaction reversal = reversal(original, 2);
    ledger.insert(reversal);

    assertThat(ledger.findReversalOf(original.id())).contains(reversal.id());
    assertThatThrownBy(() -> ledger.insert(reversal(original, 3)))
        .isInstanceOfSatisfying(
            DomainException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.ALREADY_REVERSED));
  }

  /** FR-1.5: pages are newest first by seq, with each entry's transaction time. */
  @Test
  void pagesAStatementBySeq() {
    Wallet a = wallet("USD");
    Wallet b = wallet("USD");
    for (int seq = 1; seq <= 5; seq++) {
      ledger.insert(transfer(a, b, 10 * seq, seq));
    }

    List<StatementEntry> first = ledger.findStatementPage(a.id(), Long.MAX_VALUE, 3);
    List<StatementEntry> rest = ledger.findStatementPage(a.id(), first.getLast().entry().seq(), 3);

    assertThat(first).extracting(r -> r.entry().seq()).containsExactly(5L, 4L, 3L);
    assertThat(rest).extracting(r -> r.entry().seq()).containsExactly(2L, 1L);
    assertThat(first).allSatisfy(r -> assertThat(r.createdAt()).isEqualTo(AT));
    assertThat(first.getFirst().entry().amount().minorUnits()).isEqualTo(-50);
  }

  private UUID user() {
    User user = new User(ids.newV4(), "Test", UUID.randomUUID() + "@example.test", AT);
    users.insert(user);
    return user.id();
  }

  private Wallet wallet(String currency) {
    Wallet wallet = new Wallet(ids.newV4(), user(), Money.ofMinor(0, currency), AT);
    wallets.insert(wallet);
    return wallet;
  }

  /** A transfer from {@code from} to {@code to}, both entries at {@code seq}. */
  private LedgerTransaction transfer(Wallet from, Wallet to, long amount, long seq) {
    UUID tx = ids.newV7();
    String currency = from.currency().getCurrencyCode();
    return new LedgerTransaction(
        tx,
        TransactionType.TRANSFER,
        "Rent",
        "key-" + tx,
        null,
        AT,
        List.of(
            entry(tx, from.id(), Money.ofMinor(-amount, currency), seq),
            entry(tx, to.id(), Money.ofMinor(amount, currency), seq)));
  }

  private LedgerTransaction reversal(LedgerTransaction original, long seq) {
    UUID tx = ids.newV7();
    return new LedgerTransaction(
        tx,
        TransactionType.REVERSAL,
        "Undo",
        "key-" + tx,
        original.id(),
        AT,
        original.entries().stream()
            .map(e -> entry(tx, e.walletId(), e.amount().negate(), seq))
            .toList());
  }

  private Entry entry(UUID tx, UUID wallet, Money amount, long seq) {
    byte[] hmac = new byte[32];
    Arrays.fill(hmac, (byte) seq);
    return new Entry(ids.newV7(), tx, wallet, amount, seq, hmac);
  }
}
