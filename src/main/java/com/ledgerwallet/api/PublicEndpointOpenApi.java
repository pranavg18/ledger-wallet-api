package com.ledgerwallet.api;

import com.ledgerwallet.domain.DiscrepancyType;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/** Documents runtime response rules springdoc cannot infer from the controller return types. */
@Component
final class PublicEndpointOpenApi implements OpenApiCustomizer {

  @Override
  public void customise(OpenAPI api) {
    var health = api.getPaths().get("/actuator/health");
    if (health != null && health.getGet() != null) {
      describeHealth(health.getGet());
    }

    var reconciliation = api.getPaths().get(ReconciliationController.PATH);
    if (reconciliation != null && reconciliation.getGet() != null) {
      api.getComponents()
          .addSchemas(
              ReconciliationResponse.DiscrepancyBody.class.getSimpleName(), discrepancySchema());
      api.getComponents().addSchemas("ValidationError", validationErrorSchema());
      api.getComponents().addSchemas("Problem", problemSchema());
      describeReconciliationErrors(reconciliation.getGet());
    }
  }

  private static void describeHealth(Operation operation) {
    var success = operation.getResponses().get("200");
    Set<String> formats = Set.copyOf(success.getContent().keySet());
    success.setContent(healthContent(formats, new StringSchema()._const("UP")));
    operation
        .getResponses()
        .addApiResponse(
            "503",
            new ApiResponse()
                .description("Health check failed")
                .content(
                    healthContent(
                        formats, new StringSchema()._enum(List.of("DOWN", "OUT_OF_SERVICE")))));
  }

  private static Content healthContent(Set<String> formats, Schema<?> status) {
    var content = new Content();
    for (String format : formats) {
      content.addMediaType(
          format, new MediaType().schema(object("status").addProperties("status", status)));
    }
    return content;
  }

  private static void describeReconciliationErrors(Operation operation) {
    for (ProblemType type :
        List.of(
            ProblemType.ADMIN_TOKEN_INVALID,
            ProblemType.NOT_ACCEPTABLE,
            ProblemType.INTERNAL_ERROR)) {
      var response =
          new ApiResponse()
              .description(type.title())
              .content(
                  new Content()
                      .addMediaType(
                          ProblemResponseWriter.PROBLEM_JSON.toString(),
                          new MediaType().schema(reference("Problem"))));
      if (type == ProblemType.ADMIN_TOKEN_INVALID) {
        response.addHeaderObject(
            HttpHeaders.WWW_AUTHENTICATE,
            new Header()
                .required(true)
                .schema(new StringSchema()._const(AdminTokenFilter.CHALLENGE)));
      }
      operation.getResponses().addApiResponse(Integer.toString(type.status().value()), response);
    }
  }

  private static Schema<?> discrepancySchema() {
    var money =
        object("type", "id", "expectedMinor", "actualMinor")
            .addProperties(
                "type",
                new StringSchema()
                    ._enum(
                        List.of(
                            DiscrepancyType.UNBALANCED_TRANSACTION.name(),
                            DiscrepancyType.BALANCE_MISMATCH.name(),
                            DiscrepancyType.CURRENCY_NOT_ZERO.name())))
            .addProperties("id", new StringSchema())
            .addProperties("expectedMinor", new IntegerSchema().format("int64"))
            .addProperties("actualMinor", new IntegerSchema().format("int64"));
    var chain =
        object("type", "id", "expected", "actual")
            .addProperties(
                "type", new StringSchema()._const(DiscrepancyType.HASH_CHAIN_BROKEN.name()))
            .addProperties("id", new StringSchema().format("uuid"))
            .addProperties("expected", new StringSchema().pattern("^[0-9a-f]{64}$"))
            .addProperties("actual", new StringSchema().pattern("^[0-9a-f]{64}$"));
    return new Schema<>().addOneOfItem(money).addOneOfItem(chain);
  }

  private static Schema<?> problemSchema() {
    var schema =
        object("type", "title", "status", "detail", "code")
            .additionalProperties(false)
            .addProperties(
                "type",
                new StringSchema().format("uri-reference").pattern("^/problems/[a-z0-9-]+$"))
            .addProperties("title", new StringSchema())
            .addProperties("status", new IntegerSchema().format(null))
            .addProperties("detail", new StringSchema())
            .addProperties(
                "code",
                new StringSchema()
                    ._enum(Arrays.stream(ProblemType.values()).map(ProblemType::code).toList()))
            .addProperties("errors", new ArraySchema().items(reference("ValidationError")));
    schema.setIf(
        new Schema<>()
            .addProperties("code", new Schema<>()._const(ProblemType.VALIDATION_FAILED.code())));
    schema.setThen(required("errors"));
    var nonValidation = new Schema<>();
    nonValidation.setNot(required("errors"));
    schema.setElse(nonValidation);
    return schema;
  }

  private static Schema<?> validationErrorSchema() {
    return object("detail")
        .additionalProperties(false)
        .addProperties("detail", new StringSchema())
        .addProperties("pointer", new StringSchema())
        .addProperties("parameter", new StringSchema())
        .addOneOfItem(required("pointer"))
        .addOneOfItem(required("parameter"));
  }

  private static ObjectSchema object(String... fields) {
    var schema = new ObjectSchema();
    schema.setRequired(List.of(fields));
    return schema;
  }

  private static Schema<?> required(String field) {
    return new Schema<>().addRequiredItem(field);
  }

  private static Schema<?> reference(String name) {
    return new Schema<>().$ref("#/components/schemas/" + name);
  }
}
