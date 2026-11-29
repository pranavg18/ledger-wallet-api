package com.ledgerwallet.api;

import com.ledgerwallet.api.ProblemResponseWriter.Problem;
import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.service.IdempotencyService;
import com.ledgerwallet.service.StoredResponseRenderer;
import com.ledgerwallet.service.TransactionService.TransactionView;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

/** Renders the exact API bytes persisted by idempotency for both success and business errors. */
@Component
public final class ApiStoredResponseRenderer implements StoredResponseRenderer {

  private final ProblemResponseWriter problems;

  private final tools.jackson.databind.json.JsonMapper jsonMapper;

  public ApiStoredResponseRenderer(
      tools.jackson.databind.json.JsonMapper jsonMapper, ProblemResponseWriter problems) {
    this.jsonMapper = jsonMapper;
    this.problems = problems;
  }

  @Override
  public IdempotencyService.Response render(DomainException exception) {
    Problem problem =
        Problem.of(
            ProblemType.of(exception.code()),
            exception.detail(),
            exception.violations().stream()
                .map(v -> ProblemResponseWriter.ErrorItem.pointer(v.field(), v.detail()))
                .toList());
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
