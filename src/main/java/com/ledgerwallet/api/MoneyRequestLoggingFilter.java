package com.ledgerwallet.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/** Records money-moving request outcomes without accessing headers or bodies (NFR-OBS-2). */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class MoneyRequestLoggingFilter extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(MoneyRequestLoggingFilter.class);
  private static final String TRANSACTION_ID = MoneyRequestLoggingFilter.class.getName() + ".id";

  /**
   * Supplies the committed transaction ID for logging (NFR-OBS-2). Call this with the result ID for
   * an original success. For a successful replay, read the transaction UUID from the stored 201
   * response's `id` field. Leave the attribute unset for responses without a transaction.
   */
  public static void setTransactionId(HttpServletRequest request, UUID transactionId) {
    request.setAttribute(TRANSACTION_ID, transactionId);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Operation operation = operationFor(request);
    if (operation == null) {
      chain.doFilter(request, response);
      return;
    }

    int status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
    try {
      chain.doFilter(request, response);
      status = response.getStatus();
    } finally {
      Object id = request.getAttribute(TRANSACTION_ID);
      LOG.info(
          "money_request type={} outcome={} status={} transactionId={}",
          operation,
          outcome(status),
          status,
          id instanceof UUID ? id : "-");
    }
  }

  private static Operation operationFor(HttpServletRequest request) {
    if (!HttpMethod.POST.matches(request.getMethod())) {
      return null;
    }
    var path = ServletRequestPathUtils.parse(request).pathWithinApplication();
    for (Operation operation : Operation.values()) {
      if (operation.path.matches(path)) {
        return operation;
      }
    }
    return null;
  }

  private static String outcome(int status) {
    if (status >= 500) {
      return "FAILED";
    }
    if (status >= 300) {
      return "REJECTED";
    }
    return "SUCCESS";
  }

  private enum Operation {
    DEPOSIT("/api/v1/deposits"),
    TRANSFER("/api/v1/transfers"),
    REVERSAL("/api/v1/transactions/{transactionId}/reversals");

    private final PathPattern path;

    Operation(String path) {
      this.path = PathPatternParser.defaultInstance.parse(path);
    }
  }
}
