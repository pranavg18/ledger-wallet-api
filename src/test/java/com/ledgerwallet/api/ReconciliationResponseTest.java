package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.repository.ReconciliationQueries.CurrencyTotal;
import com.ledgerwallet.repository.ReconciliationQueries.LedgerCounts;
import com.ledgerwallet.service.ReconciliationReport;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The report body matches {@code ReconciliationReport} in {@code docs/openapi.yaml} (FR-5.6). */
class ReconciliationResponseTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Instant NOW = Instant.parse("2026-11-29T10:15:30.123456Z");
  private static final UUID WALLET = UUID.fromString("3f0c2a9e-1b4d-4c8e-9a7f-5d6e7f809a1b");
  private static final UUID ENTRY = UUID.fromString("7c1e2a9e-1b4d-4c8e-9a7f-5d6e7f809a1b");

  /** FR-5.6: every required field, with checkedAt as an ISO-8601 UTC string to the microsecond. */
  @Test
  void writesEveryRequiredField() {
    JsonNode body =
        write(
            ReconciliationReport.of(
                NOW,
                new LedgerCounts(2, 4, 3),
                List.of(new CurrencyTotal("INR", 1_300, 1_300)),
                List.of()));

    assertThat(names(body))
        .containsExactly("status", "checkedAt", "counts", "totals", "discrepancies");
    assertThat(body.get("status").asString()).isEqualTo("BALANCED");
    assertThat(body.get("checkedAt").asString()).isEqualTo("2026-11-29T10:15:30.123456Z");
    assertThat(body.get("counts").toString())
        .isEqualTo("{\"transactions\":2,\"entries\":4,\"wallets\":3}");
    assertThat(body.get("totals").toString())
        .isEqualTo("[{\"currency\":\"INR\",\"debitsMinor\":1300,\"creditsMinor\":1300}]");
    assertThat(body.get("discrepancies").isArray()).isTrue();
    assertThat(body.get("discrepancies")).isEmpty();
  }

  /** ADR-0010 §5: a money discrepancy has only expectedMinor and actualMinor. */
  @Test
  void writesAMoneyDiscrepancyWithAmountsOnly() {
    JsonNode d = onlyDiscrepancy(Discrepancy.balanceMismatch(WALLET, 0, 250));

    assertThat(d.toString())
        .isEqualTo(
            "{\"type\":\"BALANCE_MISMATCH\",\"id\":\""
                + WALLET
                + "\",\"expectedMinor\":0,\"actualMinor\":250}");
  }

  /** ADR-0010 §5: a broken chain has only expected and actual, as lowercase hex. */
  @Test
  void writesABrokenChainWithHashesOnly() {
    JsonNode d =
        onlyDiscrepancy(Discrepancy.hashChainBroken(ENTRY, "ab".repeat(32), "cd".repeat(32)));

    assertThat(d.toString())
        .isEqualTo(
            "{\"type\":\"HASH_CHAIN_BROKEN\",\"id\":\""
                + ENTRY
                + "\",\"expected\":\""
                + "ab".repeat(32)
                + "\",\"actual\":\""
                + "cd".repeat(32)
                + "\"}");
  }

  private static JsonNode onlyDiscrepancy(Discrepancy discrepancy) {
    JsonNode body =
        write(
            ReconciliationReport.of(
                NOW, new LedgerCounts(0, 0, 0), List.of(), List.of(discrepancy)));
    assertThat(body.get("status").asString()).isEqualTo("DISCREPANCY");
    assertThat(body.get("discrepancies")).hasSize(1);
    return body.get("discrepancies").get(0);
  }

  private static JsonNode write(ReconciliationReport report) {
    return JSON.readTree(JSON.writeValueAsString(ReconciliationResponse.from(report)));
  }

  private static List<String> names(JsonNode node) {
    return node.propertyNames().stream().toList();
  }
}
