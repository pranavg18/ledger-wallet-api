package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.ServletException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Verifies money-request log coverage and exclusion of sensitive data (NFR-OBS-2). */
@ExtendWith(OutputCaptureExtension.class)
class MoneyRequestLoggingFilterTest {

  private final MoneyRequestLoggingFilter filter = new MoneyRequestLoggingFilter();

  /** NFR-OBS-2: record each operation using only the server-provided transaction ID and status. */
  @ParameterizedTest
  @CsvSource({
    "/api/v1/deposits, DEPOSIT",
    "/api/v1/transfers, TRANSFER",
    "/api/v1/transactions/11111111-1111-1111-1111-111111111111/reversals, REVERSAL"
  })
  void logsMoneyMovement(String route, String type, CapturedOutput output) throws Exception {
    var request = new MockHttpServletRequest("POST", "/ledger" + route);
    request.setContextPath("/ledger");
    var response = new MockHttpServletResponse();
    UUID transactionId = UUID.randomUUID();

    filter.doFilter(
        request,
        response,
        (req, res) -> {
          MoneyRequestLoggingFilter.setTransactionId(request, transactionId);
          response.setStatus(201);
        });

    assertThat(output)
        .contains(
            "money_request type="
                + type
                + " outcome=SUCCESS status=201 transactionId="
                + transactionId);
  }

  /** NFR-OBS-2: log a replay without logging its payload, the request payload or credentials. */
  @Test
  void omitsHeadersAndBodies(CapturedOutput output) throws Exception {
    var request = new MockHttpServletRequest("POST", "/api/v1/transactions/id/reversals");
    request.addHeader("X-Admin-Token", "fixture-admin-value");
    request.addHeader("Idempotency-Key", "fixture-key-value");
    request.setContent("{\"reason\":\"fixture-request-body\"}".getBytes(StandardCharsets.UTF_8));
    var response = new MockHttpServletResponse();
    UUID transactionId = UUID.randomUUID();
    filter.doFilter(
        request,
        response,
        (req, res) -> {
          MoneyRequestLoggingFilter.setTransactionId(request, transactionId);
          response.setStatus(201);
          response.addHeader("Idempotent-Replayed", "true");
          response.getWriter().write("{\"detail\":\"fixture-stored-response\"}");
        });

    assertThat(output)
        .contains(
            "money_request type=REVERSAL outcome=SUCCESS status=201 transactionId=" + transactionId)
        .doesNotContain(
            "fixture-admin-value",
            "fixture-key-value",
            "fixture-request-body",
            "fixture-stored-response");
  }

  /** NFR-OBS-2: log rejections that leave no transaction. */
  @Test
  void logsRejections(CapturedOutput output) throws Exception {
    var request = new MockHttpServletRequest("POST", "/api/v1/transactions/id/reversals");
    var response = new MockHttpServletResponse();
    filter.doFilter(request, response, (req, res) -> response.setStatus(401));
    assertThat(output)
        .contains("money_request type=REVERSAL outcome=REJECTED status=401 transactionId=-");
  }

  /** NFR-OBS-2: an unhandled failure logs an outcome and propagates without logging details. */
  @Test
  void logsFailureWithoutTheExceptionText(CapturedOutput output) {
    var request = new MockHttpServletRequest("POST", "/api/v1/deposits");
    var response = new MockHttpServletResponse();
    assertThatThrownBy(() ->
            filter.doFilter(
                request,
                response,
                (req, res) -> {
                  throw new ServletException("fixture-private-detail");
                }))
        .isInstanceOf(ServletException.class);
    assertThat(output)
        .contains("money_request type=DEPOSIT outcome=FAILED status=500 transactionId=-")
        .doesNotContain("fixture-private-detail");
  }

  /** NFR-OBS-2: unrelated paths and read-only requests do not produce money-movement logs. */
  @Test
  void skipsNonMoneyRequests(CapturedOutput output) throws Exception {
    for (var request :
        new MockHttpServletRequest[] {
          new MockHttpServletRequest("GET", "/api/v1/transfers"),
          new MockHttpServletRequest("POST", "/api/v1/transfers/other")
        }) {
      filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {});
    }
    assertThat(output).doesNotContain("money_request");
  }
}
