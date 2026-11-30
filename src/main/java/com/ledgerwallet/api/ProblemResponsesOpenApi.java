package com.ledgerwallet.api;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;

/**
 * Documents the {@link ProblemResponses} of each operation as {@code application/problem+json}
 * responses that reference the shared {@code Problem} schema, which {@link PublicEndpointOpenApi}
 * defines. springdoc can't infer them, because the exception handlers write every problem.
 *
 * <p>For an {@link IdempotentOperation} it also adds the {@code Idempotency-Key} header, which an
 * interceptor reads before the controller runs, and the {@code Idempotent-Replayed} response header
 * on each replayable status (FR-2.2, FR-2.3, FR-2.6).
 */
@Component
final class ProblemResponsesOpenApi implements OperationCustomizer {

  /** Set to {@code true} on a replayed response (FR-2.3, FR-2.6). */
  static final String REPLAYED_HEADER = "Idempotent-Replayed";

  @Override
  public Operation customize(Operation operation, HandlerMethod handlerMethod) {
    ProblemResponses problems = handlerMethod.getMethodAnnotation(ProblemResponses.class);
    if (problems != null) {
      addProblemResponses(operation, problems);
    }
    IdempotentOperation idempotent = handlerMethod.getMethodAnnotation(IdempotentOperation.class);
    if (idempotent != null) {
      addIdempotencyHeaders(operation, idempotent);
    }
    return operation;
  }

  private static void addProblemResponses(Operation operation, ProblemResponses problems) {
    Map<Integer, String> titlesByStatus =
        Arrays.stream(problems.value())
            .collect(
                Collectors.groupingBy(
                    type -> type.status().value(),
                    TreeMap::new,
                    Collectors.mapping(ProblemType::title, Collectors.joining("; "))));
    titlesByStatus.forEach((status, titles) ->
        operation
            .getResponses()
            .addApiResponse(
                Integer.toString(status),
                new ApiResponse()
                    .description(titles)
                    .content(
                        new Content()
                            .addMediaType(
                                ProblemResponseWriter.PROBLEM_JSON.toString(),
                                new MediaType()
                                    .schema(
                                        new Schema<>().$ref("#/components/schemas/Problem"))))));
    var invalidToken = ProblemType.ADMIN_TOKEN_INVALID;
    if (Arrays.asList(problems.value()).contains(invalidToken)) {
      operation
          .getResponses()
          .get(Integer.toString(invalidToken.status().value()))
          .addHeaderObject(HttpHeaders.WWW_AUTHENTICATE, adminChallengeHeader());
    }
  }

  static Header adminChallengeHeader() {
    return new Header()
        .required(true)
        .schema(new StringSchema()._const(AdminTokenFilter.CHALLENGE));
  }

  private static void addIdempotencyHeaders(Operation operation, IdempotentOperation idempotent) {
    operation.addParametersItem(
        new HeaderParameter()
            .name(IdempotencyKeyInterceptor.HEADER)
            .required(true)
            .schema(
                new StringSchema().minLength(1).maxLength(255).pattern("^[\\x20-\\x7E]{1,255}$")));
    for (int status : idempotent.replayableStatuses()) {
      ApiResponse response = operation.getResponses().get(Integer.toString(status));
      if (response == null) {
        throw new IllegalStateException(
            operation.getOperationId() + " documents no " + status + " to mark as replayable");
      }
      response.addHeaderObject(
          REPLAYED_HEADER, new Header().schema(new StringSchema()._const("true")));
    }
  }
}
