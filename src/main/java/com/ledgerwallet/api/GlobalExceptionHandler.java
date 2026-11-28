package com.ledgerwallet.api;

import com.ledgerwallet.api.ProblemResponseWriter.ErrorItem;
import com.ledgerwallet.api.ProblemResponseWriter.Problem;
import com.ledgerwallet.domain.DomainException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Turns every exception that reaches Spring MVC into a catalogued RFC 9457 problem (ADR-0010 §6,
 * NFR-USE-1, NFR-SEC-5).
 *
 * <p>Spring MVC's own exceptions (unreadable body, failed validation, type mismatch, missing
 * parameter, 404, 405, 406, 415) all pass through {@link #handleExceptionInternal}, which picks the
 * {@link ProblemType}. A {@link DomainException} maps through {@link ProblemType#of}. Anything else
 * is a 500 {@code INTERNAL_ERROR}, logged with its stack trace on the server only. No response ever
 * contains an exception message, because those can hold SQL, class names or values from the
 * database.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  static final String INTERNAL_DETAIL = "An unexpected error occurred.";
  static final String NOT_JSON_DETAIL = "The request body is not valid JSON.";

  private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  private final ProblemResponseWriter writer;

  public GlobalExceptionHandler(ProblemResponseWriter writer) {
    this.writer = writer;
  }

  /** A business or service-level rule failed (ADR-0010 §2). */
  @ExceptionHandler(DomainException.class)
  public ResponseEntity<Object> handleDomainException(DomainException e) {
    List<ErrorItem> errors =
        e.violations().stream().map(v -> ErrorItem.pointer(v.field(), v.detail())).toList();
    return writer.entity(
        Problem.of(ProblemType.of(e.code()), e.detail(), errors), new HttpHeaders());
  }

  /** Anything not mapped elsewhere: 500 with a fixed detail (NFR-SEC-5). */
  @ExceptionHandler(Exception.class)
  public ResponseEntity<Object> handleUnexpected(Exception e) {
    LOG.error("Unexpected error while handling a request", e);
    return writer.entity(
        Problem.of(ProblemType.INTERNAL_ERROR, INTERNAL_DETAIL, List.of()), new HttpHeaders());
  }

  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception ex,
      @Nullable Object body,
      HttpHeaders headers,
      HttpStatusCode statusCode,
      WebRequest request) {
    if (statusCode.is5xxServerError()) {
      return handleUnexpected(ex);
    }
    HttpHeaders keep = new HttpHeaders();
    keep.addAll(headers);
    keep.remove(HttpHeaders.CONTENT_TYPE);
    return writer.entity(toProblem(ex, statusCode.value()), keep);
  }

  private Problem toProblem(Exception ex, int status) {
    return switch (status) {
      case 404 -> Problem.of(ProblemType.NOT_FOUND, "No resource exists at this path.", List.of());
      case 405 ->
          Problem.of(
              ProblemType.METHOD_NOT_ALLOWED,
              ex instanceof HttpRequestMethodNotSupportedException m
                  ? "This path does not support the " + m.getMethod() + " method."
                  : "This path does not support this method.",
              List.of());
      case 406 ->
          Problem.of(
              ProblemType.NOT_ACCEPTABLE,
              "This endpoint can't produce any media type the request accepts.",
              List.of());
      case 415 ->
          Problem.of(
              ProblemType.UNSUPPORTED_MEDIA_TYPE,
              "The request body must be application/json.",
              List.of());
      default -> validationProblem(ex);
    };
  }

  /** Every other 4xx is invalid input: 400 {@code VALIDATION_FAILED} (NFR-USE-1, NFR-SEC-1). */
  private Problem validationProblem(Exception ex) {
    List<ErrorItem> errors = new ArrayList<>();
    String detail = null;
    if (ex instanceof MethodArgumentNotValidException invalid) {
      addBindingErrors(invalid.getBindingResult(), errors);
    } else if (ex instanceof HandlerMethodValidationException invalid) {
      invalid
          .getParameterValidationResults()
          .forEach(result ->
              result
                  .getResolvableErrors()
                  .forEach(error ->
                      errors.add(
                          ErrorItem.parameter(
                              String.valueOf(result.getMethodParameter().getParameterName()),
                              messageOf(error.getDefaultMessage())))));
    } else if (ex instanceof MethodArgumentTypeMismatchException mismatch) {
      errors.add(ErrorItem.parameter(mismatch.getName(), "has an invalid value"));
    } else if (ex instanceof TypeMismatchException mismatch && mismatch.getPropertyName() != null) {
      errors.add(ErrorItem.parameter(mismatch.getPropertyName(), "has an invalid value"));
    } else if (ex instanceof MissingServletRequestParameterException missing) {
      errors.add(ErrorItem.parameter(missing.getParameterName(), "is required"));
    } else if (ex instanceof HttpMessageNotReadableException unreadable) {
      ErrorItem item = bodyError(unreadable);
      if (item == null) {
        detail = NOT_JSON_DETAIL;
      } else {
        errors.add(item);
      }
    }
    if (detail == null) {
      detail =
          switch (errors.size()) {
            case 0 -> "The request is not valid.";
            case 1 -> "The request has 1 invalid input.";
            default -> "The request has " + errors.size() + " invalid inputs.";
          };
    }
    return Problem.of(ProblemType.VALIDATION_FAILED, detail, errors);
  }

  private static void addBindingErrors(BindingResult result, List<ErrorItem> errors) {
    for (FieldError error : result.getFieldErrors()) {
      errors.add(ErrorItem.pointer(error.getField(), messageOf(error.getDefaultMessage())));
    }
    result
        .getGlobalErrors()
        .forEach(error -> errors.add(ErrorItem.pointer("", messageOf(error.getDefaultMessage()))));
  }

  /**
   * Finds which body field Jackson rejected, from the exception's path and never from its message,
   * which names Java classes (NFR-SEC-5). Returns {@code null} for malformed JSON with no field.
   */
  private static @Nullable ErrorItem bodyError(HttpMessageNotReadableException ex) {
    for (Throwable cause = ex.getCause(); cause != null; cause = cause.getCause()) {
      if (cause instanceof UnrecognizedPropertyException unknown) {
        String parent = path(unknown);
        String field =
            parent.isEmpty() ? unknown.getPropertyName() : parent + "." + unknown.getPropertyName();
        return ErrorItem.pointer(field, "unknown field");
      }
      if (cause instanceof JacksonException jackson && !jackson.getPath().isEmpty()) {
        return ErrorItem.pointer(path(jackson), "has an invalid value");
      }
    }
    return null;
  }

  private static String path(JacksonException ex) {
    List<String> segments = new ArrayList<>();
    for (JacksonException.Reference reference : ex.getPath()) {
      if (reference.getPropertyName() != null) {
        segments.add(reference.getPropertyName());
      } else if (reference.getIndex() >= 0) {
        segments.add(Integer.toString(reference.getIndex()));
      }
    }
    if (ex instanceof UnrecognizedPropertyException unknown
        && !segments.isEmpty()
        && segments.get(segments.size() - 1).equals(unknown.getPropertyName())) {
      segments.remove(segments.size() - 1);
    }
    return String.join(".", segments);
  }

  private static String messageOf(@Nullable String message) {
    return message == null || message.isBlank() ? "is invalid" : message;
  }
}
