package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.LedgerWalletApplication;
import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.LedgerMetadataRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "ledger.test-database=hmac-key-check-only")
class HmacKeyCheckIT {

  private static final Instant NOW = Instant.parse("2026-11-29T10:15:30.123456Z");
  private static final String OTHER_KEY = "a-different-key-not-a-secret";

  @Autowired LedgerMetadataRepository metadata;
  @Autowired HmacSha256EntryHasher configuredHasher;
  @Autowired PostgreSQLContainer postgres;

  @Value("${ledger.hmac-key}")
  String configuredKey;

  /**
   * FR-4.6, ADR-0008 §5 step 2: this context's own startup found an empty ledger and stored the key
   * check for its configured key.
   */
  @Test
  void startupStoresTheConfiguredKeyOnANewLedger() {
    assertThat(metadata.ledgerHasEntries()).as("this context has its own empty ledger").isFalse();
    assertThat(metadata.find(LedgerMetadataRepository.HMAC_KEY_CHECK))
        .as("key check stored at startup (values not shown)")
        .hasValueSatisfying(stored ->
            assertThat(stored).isEqualTo(configuredHasher.mac(HmacKeyVerifier.KEY_CHECK_MESSAGE)));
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
    assertThatThrownBy(() -> verifier(OTHER_KEY).verify(NOW))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LEDGER_HMAC_KEY")
        .hasMessageNotContaining(OTHER_KEY);
  }

  /**
   * FR-4.6: the whole application, restarted on this ledger with a different {@code
   * LEDGER_HMAC_KEY}, refuses to start, and the error names the setting but never a key.
   */
  @Test
  void refusesToStartWithADifferentKey() {
    assertThatThrownBy(() -> start(OTHER_KEY).close())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LEDGER_HMAC_KEY is not the key this ledger was created with")
        .hasMessageNotContaining(OTHER_KEY)
        .hasMessageNotContaining(configuredKey);
  }

  /** FR-4.6: restarted with the key the ledger was created with, the application starts. */
  @Test
  void startsAgainWithTheCreatingKey() {
    try (ConfigurableApplicationContext restarted = start(configuredKey)) {
      assertThat(restarted.isActive()).isTrue();
    }
  }

  /**
   * Starts a second copy of the application against this class's database, on a random port, with
   * {@code key}. Command-line arguments outrank the {@code local} profile's development key.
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

  private HmacKeyVerifier verifier(String key) {
    return new HmacKeyVerifier(
        metadata, new HmacSha256EntryHasher(key.getBytes(StandardCharsets.UTF_8)));
  }
}
