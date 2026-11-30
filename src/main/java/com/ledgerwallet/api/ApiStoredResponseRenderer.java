package com.ledgerwallet.api;

import com.ledgerwallet.api.ProblemResponseWriter.ErrorItem;
import com.ledgerwallet.api.ProblemResponseWriter.Problem;
import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.StoredResponseRenderer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.stereotype.Component;

/** Renders stored domain errors with the same RFC 9457 writer as live API errors (FR-2.6). */
@Component
public final class ApiStoredResponseRenderer implements StoredResponseRenderer {

  private final ProblemResponseWriter problemWriter;

  public ApiStoredResponseRenderer(ProblemResponseWriter problemWriter) {
    this.problemWriter = problemWriter;
  }

  @Override
  public IdempotencyService.Response render(DomainException exception) {
    List<ErrorItem> errors =
        exception.violations().stream()
            .map(violation -> ErrorItem.pointer(violation.field(), violation.detail()))
            .toList();
    Problem problem = Problem.of(ProblemType.of(exception.code()), exception.detail(), errors);
    return new IdempotencyService.Response(
        problem.status(),
        ProblemResponseWriter.PROBLEM_JSON.toString(),
        new String(problemWriter.toBytes(problem), StandardCharsets.UTF_8));
  }
}
