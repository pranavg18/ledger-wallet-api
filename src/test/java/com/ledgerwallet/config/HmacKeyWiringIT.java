package com.ledgerwallet.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.e2e.E2eTestBase;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Integration tests run with the local profile's fixed development key (NFR-PORT-1, FR-4.6). */
class HmacKeyWiringIT extends E2eTestBase {

  @Autowired EntryHasher entryHasher;

  /** NFR-PORT-1: the running application hashes with the dev key, so tests need no setup. */
  @Test
  void usesTheDevelopmentKeyInTests() {
    byte[] message = "ledger-wallet-api/hmac-key-check/v1".getBytes(StandardCharsets.US_ASCII);
    HmacSha256EntryHasher devKeyHasher =
        new HmacSha256EntryHasher(HashChainConfiguration.DEV_KEY.getBytes(StandardCharsets.UTF_8));

    assertThat(entryHasher).isInstanceOf(HmacSha256EntryHasher.class);
    assertThat(((HmacSha256EntryHasher) entryHasher).mac(message))
        .isEqualTo(devKeyHasher.mac(message));
  }
}
