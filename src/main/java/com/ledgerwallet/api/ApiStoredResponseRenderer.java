package com.ledgerwallet.api;

import com.ledgerwallet.api.ProblemResponseWriter.ErrorItem;
import com.ledgerwallet.api.ProblemResponseWriter.Problem;
import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.StoredResponseRenderer;
import com.ledgerwallet.service.TransactionService.TransactionView;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Renders the exact API bytes persisted by idempotency for successes and business errors. */
@Component
public final class ApiStoredResponseRenderer implements StoredResponseRenderer {

  private final ProblemResponseWriter problems;
  private final JsonMapper jsonMapper;

  public ApiStoredResponseRenderer(JsonMapper jsonMapper, ProblemResponseWriter problems) {
    this.jsonMapper = jsonMapper;
    this.problems = problems;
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
        new String(problems.toBytes(problem), StandardCharsets.UTF_8));
  }

  @Override
  public IdempotencyService.Response renderTransaction(TransactionView transaction) {
    return new IdempotencyService.Response(
        201,
        MediaType.APPLICATION_JSON_VALUE,
        jsonMapper.writeValueAsString(TransactionResponse.of(transaction)));
  }
}
