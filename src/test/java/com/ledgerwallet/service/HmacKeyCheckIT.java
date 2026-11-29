package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.LedgerMetadataRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * The FR-4.6 key check against a real, empty ledger (ADR-0008 §5).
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

  @Autowired LedgerMetadataRepository metadata;

  /**
   * FR-4.6: the first start of an empty ledger records the key, the same key starts again, and a
   * different key is refused, all through {@code ledger_app}.
   */
  @Test
  void acceptsTheCreatingKeyAndRefusesAnyOther() {
    assertThat(metadata.ledgerHasEntries()).as("this context has its own empty ledger").isFalse();
    assertThat(metadata.find(LedgerMetadataRepository.HMAC_KEY_CHECK)).isEmpty();

    verifier("ledger-wallet-it-creating-key").verify(NOW);
    assertThat(metadata.find(LedgerMetadataRepository.HMAC_KEY_CHECK))
        .hasValueSatisfying(v -> assertThat(v).hasSize(32));

    verifier("ledger-wallet-it-creating-key").verify(NOW.plusSeconds(1));

    assertThatThrownBy(() -> verifier("a-different-key").verify(NOW.plusSeconds(2)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LEDGER_HMAC_KEY")
        .hasMessageNotContaining("a-different-key");
  }

  private HmacKeyVerifier verifier(String key) {
    return new HmacKeyVerifier(
        metadata, new HmacSha256EntryHasher(key.getBytes(StandardCharsets.UTF_8)));
  }
}
