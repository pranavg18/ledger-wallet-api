package com.ledgerwallet.api;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;

/**
 * Documents the {@link ProblemResponses} of each operation as {@code application/problem+json}
 * responses that reference the shared {@code Problem} schema, which {@link PublicEndpointOpenApi}
 * defines. springdoc can't infer them, because the exception handlers write every problem.
 */
@Component
final class ProblemResponsesOpenApi implements OperationCustomizer {

  @Override
  public Operation customize(Operation operation, HandlerMethod handlerMethod) {
    ProblemResponses problems = handlerMethod.getMethodAnnotation(ProblemResponses.class);
    if (problems == null) {
      return operation;
    }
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
    return operation;
  }
}
