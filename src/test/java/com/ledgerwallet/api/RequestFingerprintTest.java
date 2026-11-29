package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Canonical request fingerprint equivalences and distinctions (FR-2.10, TQ-1). */
class RequestFingerprintTest {

  private final RequestFingerprint fingerprints =
      new RequestFingerprint(JsonMapper.builder().build());

  /** FR-2.10: object order, whitespace and omitted nullable members do not change the hash. */
  @Test
  void canonicalizesKeyOrderWhitespaceAndNullObjectMembers() {
    assertThat(fingerprint("POST", "/api/v1/transfers", "{\"amountMinor\":12,\"memo\":null}"))
        .isEqualTo(
            fingerprint("post", "/api/v1/transfers", "{ \"memo\": null, \"amountMinor\": 12 }"));
  }

  /** FR-2.10: method, path and meaningful body values remain part of the fingerprint. */
  @Test
  void distinguishesMethodPathAndMeaningfulBodyValues() {
    byte[] baseline = fingerprint("POST", "/api/v1/transfers", "{\"amountMinor\":12}");

    assertThat(fingerprint("PUT", "/api/v1/transfers", "{\"amountMinor\":12}"))
        .isNotEqualTo(baseline);
    assertThat(fingerprint("POST", "/api/v1/deposits", "{\"amountMinor\":12}"))
        .isNotEqualTo(baseline);
    assertThat(fingerprint("POST", "/api/v1/transfers", "{\"amountMinor\":13}"))
        .isNotEqualTo(baseline);
  }

  private byte[] fingerprint(String method, String path, String body) {
    return fingerprints.compute(
        method, path, body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }
}
