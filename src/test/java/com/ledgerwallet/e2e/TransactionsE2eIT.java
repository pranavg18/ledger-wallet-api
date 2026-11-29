package com.ledgerwallet.e2e;

import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.User;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.repository.Clock;
import com.ledgerwallet.repository.IdGenerator;
import com.ledgerwallet.repository.LedgerRepository;
import com.ledgerwallet.repository.UserRepository;
import com.ledgerwallet.repository.WalletRepository;
import com.ledgerwallet.service.DefaultLedgerPostingService;
import com.ledgerwallet.service.DepositService;
import com.ledgerwallet.service.TransactionService.TransactionView;
import java.nio.charset.StandardCharsets;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transactions and statements over real HTTP, with deposits posted through the real engine until
 * {@code POST /api/v1/deposits} lands with T3.2 (FR-4.7, FR-1.5, FR-1.7, TQ-3).
 */
class TransactionsE2eIT extends E2eTestBase {

  @Autowired WalletRepository wallets;
  @Autowired UserRepository users;
  @Autowired LedgerRepository ledger;
  @Autowired Clock clock;
  @Autowired IdGenerator ids;
  @Autowired TransactionTemplate transactions;

  private DepositService deposits;

  @BeforeEach
  void setUpDeposits() {
    deposits =
        new DepositService(
            wallets,
            new DefaultLedgerPostingService(
                wallets,
                ledger,
                new HmacSha256EntryHasher("e2e-test-key".getBytes(StandardCharsets.UTF_8)),
                clock,
                ids));
  }

  /** FR-4.7, FR-1.7: both entries come back, the system side marked, with the deposit's time. */
  @Test
  void returnsADepositWithItsSystemSideMarked() {
    UUID wallet = wallet();
    UUID system = wallets.findSystemAccount(Currency.getInstance("EUR")).orElseThrow().id();
    TransactionView posted = deposit(wallet, 2_500, "Salary");
    UUID id = posted.transaction().id();

    http.get()
        .uri("/api/v1/transactions/{id}", id)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.id")
        .isEqualTo(id.toString())
        .jsonPath("$.type")
        .isEqualTo("DEPOSIT")
        .jsonPath("$.description")
        .isEqualTo("Salary")
        .jsonPath("$.reversesTransactionId")
        .isEmpty()
        .jsonPath("$.entries.length()")
        .isEqualTo(2)
        .jsonPath("$.entries[?(@.walletId == '%s')].systemAccount".formatted(system))
        .isEqualTo(List.of(true))
        .jsonPath("$.entries[?(@.walletId == '%s')].amountMinor".formatted(system))
        .isEqualTo(List.of(-2_500))
        .jsonPath("$.entries[?(@.walletId == '%s')].systemAccount".formatted(wallet))
        .isEqualTo(List.of(false))
        .jsonPath("$.entries[?(@.walletId == '%s')].amountMinor".formatted(wallet))
        .isEqualTo(List.of(2_500))
        .jsonPath("$.entries[0].currency")
        .isEqualTo("EUR")
        .jsonPath("$.entries[0].transactionId")
        .isEqualTo(id.toString())
        .jsonPath("$.createdAt")
        .exists();
  }

  /** FR-4.7: an unknown ID is 404 TRANSACTION_NOT_FOUND, a malformed one 400. */
  @Test
  void unknownTransactionsAre404() {
    http.get()
        .uri("/api/v1/transactions/{id}", UUID.randomUUID())
        .exchange()
        .expectStatus()
        .isNotFound()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("TRANSACTION_NOT_FOUND");
    http.get().uri("/api/v1/transactions/nope").exchange().expectStatus().isBadRequest();
  }

  /** FR-1.4, FR-1.5, NFR-INT-4: the balance is the deposits' total; entries page newest first. */
  @Test
  void pagesAWalletsEntriesOverHttp() {
    UUID wallet = wallet();
    for (long amount : new long[] {100, 200, 300}) {
      deposit(wallet, amount, null);
    }

    http.get()
        .uri("/api/v1/wallets/{id}", wallet)
        .exchange()
        .expectBody()
        .jsonPath("$.balanceMinor")
        .isEqualTo(600);
    String next =
        new String(
            http.get()
                .uri("/api/v1/wallets/{id}/entries?limit=2", wallet)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.items[*].amountMinor")
                .isEqualTo(List.of(300, 200))
                .jsonPath("$.items[0].systemAccount")
                .isEqualTo(false)
                .jsonPath("$.nextCursor")
                .isNotEmpty()
                .returnResult()
                .getResponseBodyContent());
    String cursor = next.replaceAll("(?s).*\"nextCursor\"\\s*:\\s*\"([^\"]+)\".*", "$1");

    http.get()
        .uri("/api/v1/wallets/{id}/entries?limit=2&cursor={c}", wallet, cursor)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.items[*].amountMinor")
        .isEqualTo(List.of(100))
        .jsonPath("$.nextCursor")
        .isEmpty();
  }

  private TransactionView deposit(UUID wallet, long amount, String description) {
    return transactions.execute(status ->
        deposits.deposit(wallet, amount, "EUR", description, UUID.randomUUID().toString()));
  }

  private UUID wallet() {
    User user = new User(ids.newV4(), "Test", UUID.randomUUID() + "@example.test", clock.now());
    users.insert(user);
    Wallet wallet = new Wallet(ids.newV4(), user.id(), Money.ofMinor(0, "EUR"), clock.now());
    wallets.insert(wallet);
    return wallet.id();
  }
}
