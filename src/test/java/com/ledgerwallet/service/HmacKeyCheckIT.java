package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.ledgerwallet.LedgerWalletApplication;
import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.LedgerMetadataRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The FR-4.6 key check against a real ledger, at startup and on a restart (ADR-0008 §5).
 *
 * <p>The {@code hmac_key_check} row is append-only and can never be cleaned up, so this class gets
 * its own Spring context, and with it its own fresh database: the property below appears nowhere
 * else. A wrong key written here can't leak into any other test.
 *
 * <p>The ledger is created with a fixed test key, set below, and never with whatever {@code
 * LEDGER_HMAC_KEY} the developer has exported. A test property outranks the environment, so the
 * result can't depend on someone's own key. And an assertion that fails never prints a key.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(
    properties = {
      "ledger.test-database=hmac-key-check-only",
      "ledger.hmac-key=" + HmacKeyCheckIT.CREATING_KEY
    })
class HmacKeyCheckIT {

  /** The key this class's ledger is created with. A test value: it protects nothing. */
  static final String CREATING_KEY = "fixture-creating-key-not-a-secret";

  /** A second test key, different from {@link #CREATING_KEY}. */
  private static final String OTHER_KEY = "fixture-other-key-not-a-secret";

  private static final Instant NOW = Instant.parse("2026-11-29T10:15:30.123456Z");

  @Autowired LedgerMetadataRepository metadata;
  @Autowired HmacSha256EntryHasher configuredHasher;
  @Autowired PostgreSQLContainer postgres;

  /**
   * FR-4.6, ADR-0008 §5 step 2: this context's own startup found an empty ledger and stored the key
   * check for {@link #CREATING_KEY}, the key set above.
   */
  @Test
  void startupStoresTheCreatingKeyOnANewLedger() {
    assertThat(metadata.ledgerHasEntries()).as("this context has its own empty ledger").isFalse();
    byte[] stored = metadata.find(LedgerMetadataRepository.HMAC_KEY_CHECK).orElseThrow();
    assertThat(stored)
        .as("key check stored at startup is CREATING_KEY's")
        .isEqualTo(hasher(CREATING_KEY).mac(HmacKeyVerifier.KEY_CHECK_MESSAGE));
  }

  /**
   * FR-4.6: through {@code ledger_app}, the configured key passes again without writing, and a
   * different key is refused with a message that shows no key.
   */
  @Test
  void acceptsTheCreatingKeyAndRefusesAnyOther() {
    byte[] before = metadata.find(LedgerMetadataRepository.HMAC_KEY_CHECK).orElseThrow();

    new HmacKeyVerifier(metadata, configuredHasher).verify(NOW);

    assertThat(metadata.find(LedgerMetadataRepository.HMAC_KEY_CHECK)).contains(before);
    Throwable refused =
        catchThrowable(() -> new HmacKeyVerifier(metadata, hasher(OTHER_KEY)).verify(NOW));
    assertNamesNoKey(refused);
    assertThat(refused)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LEDGER_HMAC_KEY");
  }

  /**
   * FR-4.6: the whole application, restarted on this ledger with a different {@code
   * LEDGER_HMAC_KEY}, refuses to start, and the error names the setting but never a key.
   */
  @Test
  void refusesToStartWithADifferentKey() {
    Throwable refused = catchThrowable(() -> start(OTHER_KEY).close());
    assertNamesNoKey(refused);
    assertThat(refused)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LEDGER_HMAC_KEY is not the key this ledger was created with");
  }

  /** FR-4.6: restarted with the key the ledger was created with, the application starts. */
  @Test
  void startsAgainWithTheCreatingKey() {
    try (ConfigurableApplicationContext restarted = start(CREATING_KEY)) {
      assertThat(restarted.isActive()).isTrue();
    }
  }

  /**
   * Starts a second copy of the application against this class's database, on a random port, with
   * {@code key}. Command-line arguments outrank both the {@code local} profile's development key
   * and an exported {@code LEDGER_HMAC_KEY}.
   */
  private ConfigurableApplicationContext start(String key) {
    return new SpringApplicationBuilder(LedgerWalletApplication.class)
        .run(
            "--server.port=0",
            "--spring.docker.compose.enabled=false",
            "--spring.datasource.url=" + postgres.getJdbcUrl(),
            "--spring.datasource.username=" + TestcontainersConfiguration.APP_ROLE,
            "--spring.datasource.password=" + TestcontainersConfiguration.APP_ROLE,
            "--spring.flyway.url=" + postgres.getJdbcUrl(),
            "--spring.flyway.user=" + TestcontainersConfiguration.OWNER_ROLE,
            "--spring.flyway.password=" + TestcontainersConfiguration.OWNER_ROLE,
            "--ledger.hmac-key=" + key);
  }

  private static HmacSha256EntryHasher hasher(String key) {
    return new HmacSha256EntryHasher(key.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Fails if there was no error, or if its message contains either test key. Only {@code true} or
   * {@code false} is compared, so a failure shows neither the key nor the message. Called before
   * any assertion that could print the message.
   */
  private static void assertNamesNoKey(Throwable error) {
    assertThat(error).as("an error was thrown").isNotNull();
    String message = String.valueOf(error.getMessage());
    for (String key : List.of(CREATING_KEY, OTHER_KEY)) {
      assertThat(message.contains(key)).as("error message contains a key (not shown)").isFalse();
    }
  }
}
