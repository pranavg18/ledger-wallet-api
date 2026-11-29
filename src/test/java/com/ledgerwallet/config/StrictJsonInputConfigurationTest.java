package com.ledgerwallet.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Strict parsing rejects what Jackson 3 accepts by default (NFR-SEC-1, NFR-SEC-2, TQ-6). */
class StrictJsonInputConfigurationTest {

  record Body(Long amountMinor, String currency, String description) {}

  private static final JsonMapper STRICT = strict();

  private static JsonMapper strict() {
    JsonMapper.Builder builder = JsonMapper.builder();
    StrictJsonInputConfiguration.applyStrictInput(builder);
    return builder.build();
  }

  /** NFR-SEC-1, NFR-SEC-2, TQ-6: every input the defaults let through now fails. */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"amountMinor\":5,\"currency\":\"INR\",\"extra\":1}",
        "{\"amountMinor\":10.5,\"currency\":\"INR\"}",
        "{\"amountMinor\":10.0,\"currency\":\"INR\"}",
        "{\"amountMinor\":1e3,\"currency\":\"INR\"}",
        "{\"amountMinor\":\"100\",\"currency\":\"INR\"}",
        "{\"amountMinor\":5,\"currency\":\"INR\",\"description\":123}",
        "{\"amountMinor\":5,\"currency\":\"INR\",\"description\":true}",
        "{\"amountMinor\":5,\"amountMinor\":7,\"currency\":\"INR\"}",
        "{\"amountMinor\":5,\"currency\":\"INR\"} {}",
        "{\"amountMinor\":99999999999999999999,\"currency\":\"INR\"}"
      })
  void rejectsInputTheJackson3DefaultsWouldAccept(String json) {
    assertThatThrownBy(() -> STRICT.readValue(json, Body.class))
        .isInstanceOf(JacksonException.class);
  }

  /** NFR-SEC-2: the largest allowed amount, 10^12 minor units, still parses exactly. */
  @Test
  void acceptsAValidBodyAtTheAmountLimit() {
    Body body =
        STRICT.readValue("{\"amountMinor\":1000000000000,\"currency\":\"INR\"}", Body.class);

    assertThat(body.amountMinor()).isEqualTo(1_000_000_000_000L);
    assertThat(body.currency()).isEqualTo("INR");
  }

  /**
   * ADR-0010 §3: a missing amount reaches Bean Validation as null instead of failing in Jackson.
   */
  @Test
  void leavesAMissingBoxedAmountForBeanValidation() {
    assertThat(STRICT.readValue("{\"currency\":\"INR\"}", Body.class).amountMinor()).isNull();
  }

  /** The defaults really are lenient, so the strict settings are needed (Jackson 3.1.7). */
  @Test
  void defaultMapperTruncatesFractionalAmounts() {
    Body lenient =
        JsonMapper.builder()
            .build()
            .readValue("{\"amountMinor\":10.5,\"currency\":\"INR\"}", Body.class);

    assertThat(lenient.amountMinor()).isEqualTo(10L);
  }
}
