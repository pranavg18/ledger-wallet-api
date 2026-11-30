package com.ledgerwallet.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.LedgerWalletApplication;
import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.e2e.E2eTestBase;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real PostgreSQL concurrency, rollback and restart checks (FR-2.5, FR-3.1 to FR-3.5, FR-4.3, TQ-2,
 * TQ-4, NFR-REL-1/2, NFR-CON-1, A-3).
 */
@TestPropertySource(
    properties = {
      "ledger.admin-token=t3-12-test-admin-token",
      "ledger.hmac-key=t3-12-test-hmac-key-not-secret",
      "spring.datasource.hikari.maximum-pool-size=64",
      "spring.datasource.hikari.connection-timeout=3000"
    })
class ConcurrencyIT extends E2eTestBase {

  private static final String ADMIN_TOKEN = "t3-12-test-admin-token";
  private static final String HMAC_KEY = "t3-12-test-hmac-key-not-secret";
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(8);
  private static final HttpClient CLIENT =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

  @LocalServerPort int port;

  @Autowired JdbcClient jdbc;
  @Autowired PostgreSQLContainer postgres;
  @Autowired JsonMapper jsonMapper;

  /**
   * FR-3.1, FR-3.2, TQ-4: simultaneous debits have a serial outcome and never overdraw a wallet.
   */
  @Test
  void concurrentDebitsMatchASerialOutcomeWithoutNegativeBalances() throws Exception {
    for (int round = 0; round < 3; round++) {
      UUID source = fundedWallet(100);
      UUID destination = emptyWallet();
      CountDownLatch ready = new CountDownLatch(50);
      CountDownLatch start = new CountDownLatch(1);
      ExecutorService workers = Executors.newFixedThreadPool(50);
      try {
        List<Future<HttpResponse<String>>> requests = new ArrayList<>();
        for (int request = 0; request < 50; request++) {
          String key = UUID.randomUUID().toString();
          requests.add(
              workers.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                  throw new IllegalStateException("start barrier timed out");
                }
                return postTransfer(source, destination, 10, key);
              }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        int successes = 0;
        int insufficientFunds = 0;
        for (Future<HttpResponse<String>> request : requests) {
          HttpResponse<String> response =
              request.get(REQUEST_TIMEOUT.toSeconds() + 5, TimeUnit.SECONDS);
          if (response.statusCode() == 201) {
            successes++;
          } else {
            assertThat(response.statusCode()).isEqualTo(422);
            assertThat(jsonMapper.readTree(response.body()).path("code").asString())
                .isEqualTo("INSUFFICIENT_FUNDS");
            insufficientFunds++;
          }
        }
        assertThat(successes).isEqualTo(10);
        assertThat(insufficientFunds).isEqualTo(40);
        assertThat(balance(source)).isZero();
        assertThat(balance(destination)).isEqualTo(100);
        assertThat(minimumClientBalance(source, destination)).isGreaterThanOrEqualTo(0);
      } finally {
        start.countDown();
        workers.shutdownNow();
        assertThat(workers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
      }
    }
  }

  /** FR-3.1, FR-3.2, TQ-4: after spending 9000, only one concurrent 6000 transfer can commit. */
  @Test
  void oneOfTwoConcurrentTransfersCanSpendTheRemainingBalance() throws Exception {
    for (int round = 0; round < 3; round++) {
      UUID source = fundedWallet(15_000);
      UUID destination = emptyWallet();
      assertThat(
              postTransfer(source, destination, 9_000, UUID.randomUUID().toString()).statusCode())
          .isEqualTo(201);

      CountDownLatch ready = new CountDownLatch(2);
      CountDownLatch start = new CountDownLatch(1);
      ExecutorService workers = Executors.newFixedThreadPool(2);
      try {
        List<Future<HttpResponse<String>>> requests = new ArrayList<>();
        for (int request = 0; request < 2; request++) {
          String key = UUID.randomUUID().toString();
          requests.add(
              workers.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                  throw new IllegalStateException("start barrier timed out");
                }
                return postTransfer(source, destination, 6_000, key);
              }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        HttpResponse<String> first =
            requests.get(0).get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        HttpResponse<String> second =
            requests.get(1).get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        assertThat(List.of(first.statusCode(), second.statusCode()))
            .containsExactlyInAnyOrder(201, 422);
        HttpResponse<String> rejected = first.statusCode() == 422 ? first : second;
        assertThat(jsonMapper.readTree(rejected.body()).path("code").asString())
            .isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(balance(source)).isZero();
        assertThat(balance(destination)).isEqualTo(15_000);
        assertThat(minimumClientBalance(source, destination)).isGreaterThanOrEqualTo(0);
      } finally {
        start.countDown();
        workers.shutdownNow();
        assertThat(workers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
      }
    }
  }

  /**
   * FR-3.4, NFR-REL-1: PostgreSQL 40001/40P01 failures restart the whole idempotent transaction.
   */
  @Test
  void retriesPostgresSerializationAndDeadlockFailuresFromFreshTransactions() throws Exception {
    UUID source = fundedWallet(100);
    UUID destination = emptyWallet();
    String succeedsAfterThree = UUID.randomUUID().toString();
    installRetryFailure(succeedsAfterThree, "40001", 3);
    try {
      HttpResponse<String> response = postTransfer(source, destination, 10, succeedsAfterThree);
      assertThat(response.statusCode()).isEqualTo(201);
      assertThat(sequenceValue()).isEqualTo(4);
      assertThat(balance(source)).isEqualTo(90);
      assertThat(balance(destination)).isEqualTo(10);
      assertThat(transactionCount(succeedsAfterThree)).isEqualTo(1);
      assertThat(idempotencyCount(succeedsAfterThree)).isEqualTo(1);
    } finally {
      removeRetryFailure();
    }

    String exhausted = UUID.randomUUID().toString();
    installRetryFailure(exhausted, "40P01", 4);
    try {
      HttpResponse<String> response = postTransfer(source, destination, 10, exhausted);
      assertThat(response.statusCode()).isEqualTo(503);
      assertThat(jsonMapper.readTree(response.body()).path("code").asString())
          .isEqualTo("CONCURRENCY_RETRY_EXHAUSTED");
      assertThat(sequenceValue()).isEqualTo(4);
      assertThat(balance(source)).isEqualTo(90);
      assertThat(balance(destination)).isEqualTo(10);
      assertThat(transactionCount(exhausted)).isZero();
      assertThat(idempotencyCount(exhausted)).isZero();
    } finally {
      removeRetryFailure();
    }
  }

  /** FR-3.5, NFR-CON-1, TQ-4: a held lock on A cannot stall an unrelated C-to-D transfer. */
  @Test
  void transferOnDisjointWalletsDoesNotWaitForAnUnrelatedRowLock() throws Exception {
    for (int round = 0; round < 3; round++) {
      UUID locked = fundedWallet(1_000);
      UUID source = fundedWallet(100);
      UUID destination = emptyWallet();
      try (Connection blocker = postgresConnection()) {
        lockWallet(blocker, locked);
        long started = System.nanoTime();
        HttpResponse<String> response =
            postTransfer(source, destination, 25, UUID.randomUUID().toString());
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(elapsedMillis).as("unrelated lock wait (ms)").isLessThan(2_000);
      }
    }
  }

  /**
   * FR-2.5, FR-2.6, TQ-4, A-3: an in-flight duplicate receives an immediate 409 without posting
   * twice.
   */
  @Test
  void inFlightDuplicateGets409AndTheFirstRequestPostsOnce() throws Exception {
    for (int round = 0; round < 3; round++) {
      UUID source = fundedWallet(1_000);
      UUID destination = emptyWallet();
      String key = UUID.randomUUID().toString();
      Connection blocker = postgresConnection();
      ExecutorService firstWorker = Executors.newSingleThreadExecutor();
      try {
        lockWallet(blocker, source);
        Future<HttpResponse<String>> first =
            firstWorker.submit(() -> postTransfer(source, destination, 75, key));
        assertThat(awaitAdvisoryKeyLock(key, Duration.ofSeconds(5)))
            .as("first request owns its advisory key lock before the duplicate starts")
            .isTrue();

        long started = System.nanoTime();
        HttpResponse<String> duplicate = postTransfer(source, destination, 75, key);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertThat(duplicate.statusCode()).isEqualTo(409);
        assertThat(jsonMapper.readTree(duplicate.body()).path("code").asString())
            .isEqualTo("IDEMPOTENCY_REQUEST_IN_PROGRESS");
        assertThat(elapsedMillis).as("duplicate response time (ms)").isLessThan(2_000);

        blocker.commit();
        assertThat(first.get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS).statusCode())
            .isEqualTo(201);
        assertThat(balance(source)).isEqualTo(925);
        assertThat(balance(destination)).isEqualTo(75);
        assertThat(idempotencyCount(key)).isEqualTo(1);
      } finally {
        if (!blocker.isClosed()) {
          blocker.rollback();
          blocker.close();
        }
        firstWorker.shutdownNow();
        assertThat(firstWorker.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
      }
    }
  }

  /** FR-4.3, TQ-4: two different keys racing to reverse one transaction produce one reversal. */
  @Test
  void concurrentReversalsProduceOneCreatedAndOneAlreadyReversed() throws Exception {
    for (int round = 0; round < 3; round++) {
      UUID source = fundedWallet(500);
      UUID destination = emptyWallet();
      UUID original =
          transactionId(postTransfer(source, destination, 100, UUID.randomUUID().toString()));
      CountDownLatch ready = new CountDownLatch(2);
      CountDownLatch start = new CountDownLatch(1);
      ExecutorService workers = Executors.newFixedThreadPool(2);
      try {
        List<Future<HttpResponse<String>>> requests = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
          String key = UUID.randomUUID().toString();
          requests.add(
              workers.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                  throw new IllegalStateException("start barrier timed out");
                }
                return postReversal(original, key);
              }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        HttpResponse<String> first =
            requests.get(0).get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        HttpResponse<String> second =
            requests.get(1).get(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        assertThat(List.of(first.statusCode(), second.statusCode()))
            .containsExactlyInAnyOrder(201, 409);
        HttpResponse<String> rejected = first.statusCode() == 409 ? first : second;
        assertThat(jsonMapper.readTree(rejected.body()).path("code").asString())
            .isEqualTo("ALREADY_REVERSED");
        assertThat(reversalCount(original)).isEqualTo(1);
      } finally {
        start.countDown();
        workers.shutdownNow();
        assertThat(workers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
      }
    }
  }

  /**
   * TQ-2, FR-2.6, NFR-REL-1: a PostgreSQL failure after the first entry leaves no partial transfer.
   */
  @Test
  void failureAfterFirstEntryRollsBackLedgerBalancesAndIdempotency() throws Exception {
    UUID source = fundedWallet(500);
    UUID destination = emptyWallet();
    String key = UUID.randomUUID().toString();
    installSecondEntryFailure(key);
    try {
      HttpResponse<String> response = postTransfer(source, destination, 125, key);
      assertThat(response.statusCode()).isBetween(500, 599);
      assertThat(balance(source)).isEqualTo(500);
      assertThat(balance(destination)).isZero();
      assertThat(transactionCount(key)).isZero();
      assertThat(entryCount(key)).isZero();
      assertThat(idempotencyCount(key)).isZero();
    } finally {
      removeSecondEntryFailure();
    }
  }

  /** NFR-REL-2, NFR-REL-1: balances and the committed transaction remain readable after restart. */
  @Test
  void committedTransferSurvivesApplicationRestart() throws Exception {
    UUID source = fundedWallet(500);
    UUID destination = emptyWallet();
    HttpResponse<String> response =
        postTransfer(source, destination, 125, UUID.randomUUID().toString());
    assertThat(response.statusCode()).isEqualTo(201);
    UUID transactionId = transactionId(response);

    try (ConfigurableApplicationContext restarted =
        new SpringApplicationBuilder(LedgerWalletApplication.class)
            .run(
                "--server.port=0",
                "--spring.docker.compose.enabled=false",
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + TestcontainersConfiguration.APP_ROLE,
                "--spring.datasource.password=" + TestcontainersConfiguration.APP_ROLE,
                "--spring.flyway.url=" + postgres.getJdbcUrl(),
                "--spring.flyway.user=" + TestcontainersConfiguration.OWNER_ROLE,
                "--spring.flyway.password=" + TestcontainersConfiguration.OWNER_ROLE,
                "--ledger.hmac-key=" + HMAC_KEY,
                "--ledger.admin-token=" + ADMIN_TOKEN)) {
      int restartedPort =
          restarted.getEnvironment().getProperty("local.server.port", Integer.class);
      RestTestClient restartedHttp =
          RestTestClient.bindToServer().baseUrl("http://localhost:" + restartedPort).build();
      restartedHttp
          .get()
          .uri("/api/v1/wallets/{id}", source)
          .exchange()
          .expectStatus()
          .isOk()
          .expectBody()
          .jsonPath("$.balanceMinor")
          .isEqualTo(375);
      restartedHttp
          .get()
          .uri("/api/v1/wallets/{id}", destination)
          .exchange()
          .expectStatus()
          .isOk()
          .expectBody()
          .jsonPath("$.balanceMinor")
          .isEqualTo(125);
      restartedHttp
          .get()
          .uri("/api/v1/transactions/{id}", transactionId)
          .exchange()
          .expectStatus()
          .isOk()
          .expectBody()
          .jsonPath("$.type")
          .isEqualTo("TRANSFER");
    }
  }

  private HttpResponse<String> postTransfer(UUID source, UUID destination, long amount, String key)
      throws Exception {
    String body =
        "{\"sourceWalletId\":\""
            + source
            + "\",\"destinationWalletId\":\""
            + destination
            + "\",\"amountMinor\":"
            + amount
            + ",\"currency\":\"INR\"}";
    HttpRequest request =
        HttpRequest.newBuilder(baseUri().resolve("/api/v1/transfers"))
            .timeout(REQUEST_TIMEOUT)
            .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
            .header("Idempotency-Key", key)
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build();
    return CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  private HttpResponse<String> postReversal(UUID original, String key) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(baseUri().resolve("/api/v1/transactions/" + original + "/reversals"))
            .timeout(REQUEST_TIMEOUT)
            .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
            .header("X-Admin-Token", ADMIN_TOKEN)
            .header("Idempotency-Key", key)
            .POST(HttpRequest.BodyPublishers.ofString("{\"reason\":\"concurrency check\"}"))
            .build();
    return CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  private URI baseUri() {
    return URI.create("http://localhost:" + port);
  }

  private long balance(UUID wallet) {
    return jdbc.sql("SELECT balance_minor FROM wallets WHERE id = :id")
        .param("id", wallet)
        .query(Long.class)
        .single();
  }

  private UUID emptyWallet() {
    UUID userId =
        http.post()
            .uri("/api/v1/users")
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("name", "T3.12 concurrency", "email", UUID.randomUUID() + "@example.test"))
            .exchange()
            .expectStatus()
            .isCreated()
            .expectBody(com.ledgerwallet.api.UserResponse.class)
            .returnResult()
            .getResponseBody()
            .id();
    return http.post()
        .uri("/api/v1/users/{id}/wallets", userId)
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("currency", "INR"))
        .exchange()
        .expectStatus()
        .isCreated()
        .expectBody(com.ledgerwallet.api.WalletResponse.class)
        .returnResult()
        .getResponseBody()
        .id();
  }

  private long minimumClientBalance(UUID source, UUID destination) {
    return jdbc.sql("SELECT MIN(balance_minor) FROM wallets WHERE id IN (:source, :destination)")
        .param("source", source)
        .param("destination", destination)
        .query(Long.class)
        .single();
  }

  private int idempotencyCount(String key) {
    return jdbc.sql("SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = :key")
        .param("key", key)
        .query(Integer.class)
        .single();
  }

  private int transactionCount(String key) {
    return jdbc.sql("SELECT COUNT(*) FROM ledger_transactions WHERE idempotency_key = :key")
        .param("key", key)
        .query(Integer.class)
        .single();
  }

  private int entryCount(String key) {
    return jdbc.sql(
            "SELECT COUNT(*) FROM ledger_entries e JOIN ledger_transactions t "
                + "ON t.id = e.transaction_id WHERE t.idempotency_key = :key")
        .param("key", key)
        .query(Integer.class)
        .single();
  }

  private int reversalCount(UUID original) {
    return jdbc.sql("SELECT COUNT(*) FROM ledger_transactions WHERE reverses_transaction_id = :id")
        .param("id", original)
        .query(Integer.class)
        .single();
  }

  private UUID transactionId(HttpResponse<String> response) throws Exception {
    return UUID.fromString(jsonMapper.readTree(response.body()).path("id").asString());
  }

  private Connection postgresConnection() throws Exception {
    Connection connection =
        DriverManager.getConnection(
            postgres.getJdbcUrl(),
            TestcontainersConfiguration.APP_ROLE,
            TestcontainersConfiguration.APP_ROLE);
    connection.setAutoCommit(false);
    return connection;
  }

  private static void lockWallet(Connection connection, UUID wallet) throws Exception {
    try (PreparedStatement statement =
        connection.prepareStatement("SELECT id FROM wallets WHERE id = ? FOR UPDATE")) {
      statement.setObject(1, wallet);
      try (ResultSet rows = statement.executeQuery()) {
        assertThat(rows.next()).isTrue();
      }
    }
  }

  private boolean awaitAdvisoryKeyLock(String key, Duration timeout) throws Exception {
    byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
    long lockId = ByteBuffer.wrap(hash, 0, Long.BYTES).order(ByteOrder.BIG_ENDIAN).getLong();
    long upper = (lockId >>> 32) & 0xffff_ffffL;
    long lower = lockId & 0xffff_ffffL;
    long deadline = System.nanoTime() + timeout.toNanos();
    while (System.nanoTime() < deadline) {
      Boolean held =
          jdbc.sql(
                  "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE locktype = 'advisory' AND granted "
                      + "AND objsubid = 1 AND classid::bigint = :upper AND objid::bigint = :lower)")
              .param("upper", upper)
              .param("lower", lower)
              .query(Boolean.class)
              .single();
      if (held) return true;
      Thread.sleep(25);
    }
    return false;
  }

  private void installSecondEntryFailure(String key) throws Exception {
    try (Connection owner =
            DriverManager.getConnection(
                postgres.getJdbcUrl(),
                TestcontainersConfiguration.OWNER_ROLE,
                TestcontainersConfiguration.OWNER_ROLE);
        Statement statement = owner.createStatement()) {
      statement.execute("DROP TRIGGER IF EXISTS t312_fail_second_entry ON ledger_entries");
      statement.execute("DROP FUNCTION IF EXISTS t312_fail_second_entry()");
      statement.execute(
          "CREATE FUNCTION t312_fail_second_entry() RETURNS trigger LANGUAGE plpgsql AS $$ "
              + "BEGIN IF EXISTS (SELECT 1 FROM ledger_entries WHERE transaction_id = NEW.transaction_id) "
              + "AND (SELECT idempotency_key FROM ledger_transactions WHERE id = NEW.transaction_id) = '"
              + key
              + "' THEN RAISE EXCEPTION 'injected T3.12 failure' USING ERRCODE = 'P0001'; "
              + "END IF; RETURN NEW; END $$");
      statement.execute(
          "CREATE TRIGGER t312_fail_second_entry BEFORE INSERT ON ledger_entries "
              + "FOR EACH ROW EXECUTE FUNCTION t312_fail_second_entry()");
    }
  }

  private void installRetryFailure(String key, String sqlState, int failures) throws Exception {
    try (Connection owner =
            DriverManager.getConnection(
                postgres.getJdbcUrl(),
                TestcontainersConfiguration.OWNER_ROLE,
                TestcontainersConfiguration.OWNER_ROLE);
        Statement statement = owner.createStatement()) {
      statement.execute("DROP TRIGGER IF EXISTS t312_retry_failure ON ledger_transactions");
      statement.execute("DROP FUNCTION IF EXISTS t312_retry_failure()");
      statement.execute("DROP SEQUENCE IF EXISTS t312_retry_attempts");
      statement.execute("CREATE SEQUENCE t312_retry_attempts START WITH 1");
      statement.execute("GRANT SELECT ON SEQUENCE t312_retry_attempts TO ledger_app");
      statement.execute(
          "CREATE FUNCTION t312_retry_failure() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER "
              + "SET search_path = pg_catalog, public AS $$ DECLARE attempt bigint; BEGIN "
              + "IF NEW.idempotency_key = '"
              + key
              + "' THEN "
              + "attempt := nextval('public.t312_retry_attempts'); "
              + "IF attempt <= "
              + failures
              + " THEN RAISE EXCEPTION 'injected T3.12 retry' "
              + "USING ERRCODE = '"
              + sqlState
              + "'; END IF; END IF; RETURN NEW; END $$");
      statement.execute(
          "CREATE TRIGGER t312_retry_failure BEFORE INSERT ON ledger_transactions "
              + "FOR EACH ROW EXECUTE FUNCTION t312_retry_failure()");
    }
  }

  private long sequenceValue() {
    return jdbc.sql("SELECT last_value FROM t312_retry_attempts").query(Long.class).single();
  }

  private void removeRetryFailure() throws Exception {
    try (Connection owner =
            DriverManager.getConnection(
                postgres.getJdbcUrl(),
                TestcontainersConfiguration.OWNER_ROLE,
                TestcontainersConfiguration.OWNER_ROLE);
        Statement statement = owner.createStatement()) {
      statement.execute("DROP TRIGGER IF EXISTS t312_retry_failure ON ledger_transactions");
      statement.execute("DROP FUNCTION IF EXISTS t312_retry_failure()");
      statement.execute("DROP SEQUENCE IF EXISTS t312_retry_attempts");
    }
  }

  private void removeSecondEntryFailure() throws Exception {
    try (Connection owner =
            DriverManager.getConnection(
                postgres.getJdbcUrl(),
                TestcontainersConfiguration.OWNER_ROLE,
                TestcontainersConfiguration.OWNER_ROLE);
        Statement statement = owner.createStatement()) {
      statement.execute("DROP TRIGGER IF EXISTS t312_fail_second_entry ON ledger_entries");
      statement.execute("DROP FUNCTION IF EXISTS t312_fail_second_entry()");
    }
  }
}
