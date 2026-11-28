package com.ledgerwallet.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.e2e.E2eTestBase;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

/**
 * The running application hashes with the configured key: the developer's {@code LEDGER_HMAC_KEY}
 * if one is exported, otherwise the {@code local} profile's fixed development key (NFR-PORT-1,
 * FR-4.6). Both cases are deterministic, so the test passes whatever the shell exports.
 */
class HmacKeyWiringIT extends E2eTestBase {

  @Autowired EntryHasher entryHasher;

  @Value("${ledger.hmac-key}")
  String configuredKey;

  /**
   * NFR-PORT-1: without an exported key, the local profile supplies the dev key; with one, it wins.
   */
  @Test
  void fallsBackToTheDevelopmentKeyOnlyWhenNoneIsExported() {
    String exported = System.getenv("LEDGER_HMAC_KEY");

    assertThat(configuredKey)
        .isEqualTo(exported != null ? exported : HashChainConfiguration.DEV_KEY);
  }

  /** FR-4.6: the hasher bean uses exactly the configured key. */
  @Test
  void hashesWithTheConfiguredKey() {
    byte[] message = "ledger-wallet-api/hmac-key-check/v1".getBytes(StandardCharsets.US_ASCII);
    HmacSha256EntryHasher expected =
        new HmacSha256EntryHasher(configuredKey.getBytes(StandardCharsets.UTF_8));

    assertThat(entryHasher).isInstanceOf(HmacSha256EntryHasher.class);
    assertThat(((HmacSha256EntryHasher) entryHasher).mac(message)).isEqualTo(expected.mac(message));
  }
}
