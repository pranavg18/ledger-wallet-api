package com.ledgerwallet.config;

import com.ledgerwallet.domain.HmacSha256EntryHasher;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Creates the FR-4.6 hash chain HMAC from {@code LEDGER_HMAC_KEY} (ADR-0008 §5).
 *
 * <p>The key is the UTF-8 bytes of the value, exactly as set. If it is unset or empty, the
 * application refuses to start (FR-4.6), and the error names the setting, never a value. Local runs
 * and tests use the {@code local} profile, which provides the fixed, non-secret {@link #DEV_KEY}
 * unless {@code LEDGER_HMAC_KEY} is set (NFR-PORT-1). A warning is logged whenever that key is in
 * use. The check against the key the ledger was created with ({@code ledger_metadata}) runs at
 * startup, in {@link HmacKeyCheckConfiguration}.
 */
@Configuration(proxyBeanMethods = false)
public class HashChainConfiguration {

  /**
   * The development and test key. It is public on purpose: it protects nothing and must never be
   * used outside local runs and tests (NFR-PORT-1, NFR-SEC-3).
   */
  public static final String DEV_KEY = "ledger-wallet-local-test-only";

  private static final Logger LOG = LoggerFactory.getLogger(HashChainConfiguration.class);

  /** Declared as the HMAC type, so the startup key check can use its {@code mac} as well. */
  @Bean
  HmacSha256EntryHasher entryHasher(@Value("${ledger.hmac-key:}") String key) {
    return create(key);
  }

  /**
   * Builds the hasher, or fails startup if the key is missing.
   *
   * @throws IllegalStateException if {@code key} is {@code null} or empty
   */
  static HmacSha256EntryHasher create(String key) {
    if (key == null || key.isEmpty()) {
      throw new IllegalStateException(
          "LEDGER_HMAC_KEY is not set. Set it to the ledger's HMAC key (FR-4.6). Local runs and"
              + " tests get a fixed development key from the 'local' profile.");
    }
    if (DEV_KEY.equals(key)) {
      LOG.warn(
          "Using the fixed development HMAC key. Never use it outside local runs and tests"
              + " (NFR-PORT-1).");
    }
    return new HmacSha256EntryHasher(key.getBytes(StandardCharsets.UTF_8));
  }
}
