package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.e2e.E2eTestBase;
import com.ledgerwallet.service.DepositService;
import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.RetryOnConcurrencyFailure;
import com.ledgerwallet.service.StoredResponseRenderer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FR-5.1's acceptance test: reconciliation runs while transfers commit, and every report is {@code
 * BALANCED} and consistent with itself.
 *
 * <p>Every transfer moves exactly 1, so a report's own numbers must agree: the INR credits equal
 * the deposits plus one per transfer, where the number of transfers comes from the report's {@code
 * counts}. Totals and counts come from different queries, so a report that wasn't read from one
 * snapshot would break that equation as soon as a transfer committed between them. Each run is one
 * REPEATABLE READ snapshot, so it never does.
 *
 * <p>Gets its own context and fresh database (the database property appears nowhere else), so every
 * transaction in it is one of this test's deposits or transfers.
 */
@TestPropertySource(
    properties = {
      "ledger.admin-token=" + ReconciliationDuringTransfersIT.TOKEN,
      "ledger.test-database=reconciliation-during-transfers-only"
    })
class ReconciliationDuringTransfersIT extends E2eTestBase {

  static final String TOKEN = "it-live-recon-token-not-a-secret";
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final int WALLETS = 8;
  private static final long DEPOSIT = 1_000_000;
  private static final int CLIENTS = 4;
  private static final int TRANSFERS_PER_CLIENT = 40;

  /** How long the clients may take. The reconciliation loop fails the test once it passes. */
  private static final Duration TRANSFERS_DEADLINE = Duration.ofMinutes(1);

  @LocalServerPort int port;
  @Autowired DepositService deposits;
  @Autowired IdempotencyService idempotency;
  @Autowired RetryOnConcurrencyFailure retry;
  @Autowired StoredResponseRenderer renderer;

  /** FR-5.1: no run during live transfers reports a discrepancy or a mixed snapshot. */
  @Test
  void everyRunDuringLiveTransfersIsBalancedAndConsistent() throws Exception {
    List<UUID> wallets = new ArrayList<>();
    for (int i = 0; i < WALLETS; i++) {
      UUID wallet = wallet();
      deposit(wallet);
      wallets.add(wallet);
    }

    List<JsonNode> reports = new ArrayList<>();
    int created = 0;
    ExecutorService clients = Executors.newFixedThreadPool(CLIENTS, daemon());
    try {
      List<Future<Integer>> sent = new ArrayList<>();
      for (int c = 0; c < CLIENTS; c++) {
        sent.add(clients.submit(() -> transferRandomly(wallets)));
      }
      clients.shutdown();

      long deadline = System.nanoTime() + TRANSFERS_DEADLINE.toNanos();
      while (!clients.isTerminated()) {
        assertThat(System.nanoTime() - deadline)
            .as("all transfers finished within %s", TRANSFERS_DEADLINE)
            .isNegative();
        reports.add(reconcile());
      }
      for (Future<Integer> f : sent) {
        created += f.get();
      }
    } finally {
      clients.shutdownNow();
    }
    reports.add(reconcile());

    assertThat(created).isEqualTo(CLIENTS * TRANSFERS_PER_CLIENT);
    for (JsonNode report : reports) {
      assertBalancedAndConsistent(report);
    }
    long finalTransactions = transactions(reports.getLast());
    assertThat(finalTransactions).isEqualTo(WALLETS + created);
    assertThat(reports)
        .as("at least one run happened while transfers were still committing")
        .anySatisfy(
            r -> assertThat(transactions(r)).isGreaterThan(WALLETS).isLessThan(finalTransactions));
  }

  private static void assertBalancedAndConsistent(JsonNode report) {
    assertThat(report.get("status").asString()).isEqualTo("BALANCED");
    assertThat(report.get("discrepancies")).isEmpty();
    long transactions = transactions(report);
    assertThat(report.get("counts").get("entries").asLong()).isEqualTo(2 * transactions);
    JsonNode inr = report.get("totals").get(0);
    assertThat(inr.get("currency").asString()).isEqualTo("INR");
    long transfers = transactions - WALLETS;
    assertThat(inr.get("creditsMinor").asLong())
        .as("credits of a report counting %d transactions", transactions)
        .isEqualTo(WALLETS * DEPOSIT + transfers);
    assertThat(inr.get("debitsMinor").asLong()).isEqualTo(inr.get("creditsMinor").asLong());
  }

  private static long transactions(JsonNode report) {
    return report.get("counts").get("transactions").asLong();
  }

  /** Daemon threads, so a client stuck on a request can't keep the test JVM alive. */
  private static ThreadFactory daemon() {
    return task -> {
      Thread thread = new Thread(task, "live-transfer-client");
      thread.setDaemon(true);
      return thread;
    };
  }

  /** One client: transfers of 1 between random distinct wallets, each with a fresh key. */
  private int transferRandomly(List<UUID> wallets) {
    RestTestClient client =
        RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    ThreadLocalRandom random = ThreadLocalRandom.current();
    int created = 0;
    for (int i = 0; i < TRANSFERS_PER_CLIENT; i++) {
      int from = random.nextInt(WALLETS);
      int to = (from + 1 + random.nextInt(WALLETS - 1)) % WALLETS;
      client
          .post()
          .uri("/api/v1/transfers")
          .header("Idempotency-Key", UUID.randomUUID().toString())
          .contentType(MediaType.APPLICATION_JSON)
          .body(
              "{\"sourceWalletId\":\""
                  + wallets.get(from)
                  + "\",\"destinationWalletId\":\""
                  + wallets.get(to)
                  + "\",\"amountMinor\":1,\"currency\":\"INR\"}")
          .exchange()
          .expectStatus()
          .isCreated();
      created++;
    }
    return created;
  }

  private JsonNode reconcile() {
    String body =
        http.get()
            .uri(ReconciliationController.PATH)
            .header(AdminTokenFilter.HEADER, TOKEN)
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(String.class)
            .returnResult()
            .getResponseBody();
    assertThat(body).isNotNull();
    return JSON.readTree(body);
  }

  private UUID wallet() {
    UUID user =
        http.post()
            .uri("/api/v1/users")
            .contentType(MediaType.APPLICATION_JSON)
            .body("{\"name\":\"Live IT\",\"email\":\"" + UUID.randomUUID() + "@example.test\"}")
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody(UserResponse.class)
            .returnResult()
            .getResponseBody()
            .id();
    return http.post()
        .uri("/api/v1/users/{id}/wallets", user)
        .contentType(MediaType.APPLICATION_JSON)
        .body("{\"currency\":\"INR\"}")
        .exchange()
        .expectStatus()
        .isCreated()
        .expectBody(WalletResponse.class)
        .returnResult()
        .getResponseBody()
        .id();
  }

  /** Funds {@code wallet} through the idempotency service, as the deposit endpoint will. */
  private void deposit(UUID wallet) {
    String key = UUID.randomUUID().toString();
    retry.execute(() ->
        idempotency.execute(
            key,
            new byte[32],
            () -> renderer.renderTransaction(deposits.deposit(wallet, DEPOSIT, "INR", null, key))));
  }
}
