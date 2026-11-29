package com.ledgerwallet.api;

import com.ledgerwallet.api.ProblemResponseWriter.Problem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** Validates and exposes the key before a money-moving request reaches its controller (FR-2.2). */
@Component
public final class IdempotencyKeyInterceptor implements HandlerInterceptor {

  /** Header shared by deposits, transfers and reversals (FR-2.2). */
  public static final String HEADER = "Idempotency-Key";

  /** Request attribute containing the one validated key. */
  public static final String REQUEST_ATTRIBUTE = IdempotencyKeyInterceptor.class.getName() + ".key";

  private static final String MISSING_DETAIL = "An Idempotency-Key header is required.";
  private static final String INVALID_DETAIL =
      "Idempotency-Key must contain one value of 1 to 255 printable ASCII characters.";

  private final ProblemResponseWriter writer;

  public IdempotencyKeyInterceptor(ProblemResponseWriter writer) {
    this.writer = writer;
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws IOException {
    List<String> values = Collections.list(request.getHeaders(HEADER));
    ProblemType error = IdempotencyKeyValidator.errorFor(values);
    if (error != null) {
      writer.write(
          response,
          Problem.of(
              error,
              error == ProblemType.IDEMPOTENCY_KEY_MISSING ? MISSING_DETAIL : INVALID_DETAIL,
              List.of()));
      return false;
    }
    request.setAttribute(REQUEST_ATTRIBUTE, values.getFirst());
    return true;
  }
}
