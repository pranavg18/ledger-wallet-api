package com.ledgerwallet.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.domain.EntryHasher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** The hash chain key is required, and the dev key is flagged (FR-4.6, NFR-PORT-1, NFR-SEC-3). */
@ExtendWith(OutputCaptureExtension.class)
class HashChainConfigurationTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(HashChainConfiguration.class);

  /** FR-4.6: with no key the application refuses to start, and says which setting is missing. */
  @Test
  void refusesToStartWithoutAKey() {
    runner.run(context -> {
      assertThat(context).hasFailed();
      assertThat(context.getStartupFailure())
          .rootCause()
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("LEDGER_HMAC_KEY");
    });
  }

  /** FR-4.6: an empty key is the same as no key. */
  @Test
  void refusesToStartWithAnEmptyKey() {
    runner.withPropertyValues("ledger.hmac-key=").run(context -> assertThat(context).hasFailed());
  }

  /** NFR-SEC-3: a real key starts the hasher without a warning, and is never logged. */
  @Test
  void startsWithARealKeyWithoutWarning(CapturedOutput output) {
    runner
        .withPropertyValues("ledger.hmac-key=a-real-looking-key-from-the-environment")
        .run(context -> assertThat(context).hasSingleBean(EntryHasher.class));

    assertThat(output).doesNotContain("development HMAC key").doesNotContain("a-real-looking-key");
  }

  /** NFR-PORT-1: the fixed dev key works but is flagged at startup. */
  @Test
  void warnsWhenTheDevelopmentKeyIsUsed(CapturedOutput output) {
    runner
        .withPropertyValues("ledger.hmac-key=" + HashChainConfiguration.DEV_KEY)
        .run(context -> assertThat(context).hasSingleBean(EntryHasher.class));

    assertThat(output).contains("Using the fixed development HMAC key");
  }
}
