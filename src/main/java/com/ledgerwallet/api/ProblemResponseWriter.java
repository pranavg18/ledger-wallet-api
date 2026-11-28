package com.ledgerwallet.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Serialises every error response as an RFC 9457 problem (ADR-0010 §1, NFR-USE-1).
 *
 * <p>This is the one place problems become bytes. The exception handler, the {@code /error}
 * controller and the admin token filter (which runs outside Spring MVC) all use it, so every error
 * has the same shape. The idempotency service's stored responses (ADR-0007) reuse these exact
 * bytes. The body is always {@code application/problem+json}, even when the client's {@code Accept}
 * lists only {@code application/json}, which RFC 9457 allows.
 */
@Component
public class ProblemResponseWriter {

  /** {@code application/problem+json}. */
  public static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

  private final JsonMapper jsonMapper;

  public ProblemResponseWriter(JsonMapper jsonMapper) {
    this.jsonMapper = jsonMapper;
  }

  /**
   * One problem body. {@code instance} is deliberately absent (ADR-0010 §1), and {@code errors}
   * appears only for {@code VALIDATION_FAILED}.
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonPropertyOrder({"type", "title", "status", "detail", "code", "errors"})
  public record Problem(
      String type, String title, int status, String detail, String code, List<ErrorItem> errors) {

    /**
     * Builds the problem for a catalogue entry. The errors are sorted by locator, so the same
     * request always gives the same bytes (ADR-0010 §3).
     *
     * @param detail a client-safe English sentence, never containing stack traces, SQL or class
     *     names (NFR-SEC-5)
     */
    public static Problem of(ProblemType problemType, String detail, List<ErrorItem> errors) {
      Objects.requireNonNull(problemType, "problemType");
      Objects.requireNonNull(detail, "detail");
      List<ErrorItem> sorted =
          errors == null || errors.isEmpty()
              ? null
              : errors.stream().sorted(Comparator.comparing(ErrorItem::locator)).toList();
      return new Problem(
          problemType.type(),
          problemType.title(),
          problemType.status().value(),
          detail,
          problemType.code(),
          sorted);
    }
  }

  /**
   * One invalid input on a {@code VALIDATION_FAILED} problem (ADR-0010 §3). Exactly one of {@code
   * pointer} (a JSON Pointer into the body) and {@code parameter} (a path or query parameter name)
   * is set.
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonPropertyOrder({"pointer", "parameter", "detail"})
  public record ErrorItem(String pointer, String parameter, String detail) {

    /**
     * An invalid body field.
     *
     * @param path the field's path as Spring or Jackson report it, e.g. {@code amountMinor} or
     *     {@code items[0].name}; turned into a JSON Pointer such as {@code #/items/0/name}
     */
    public static ErrorItem pointer(String path, String detail) {
      return new ErrorItem(toJsonPointer(path), null, detail);
    }

    /** An invalid path or query parameter, e.g. {@code transactionId}. */
    public static ErrorItem parameter(String name, String detail) {
      return new ErrorItem(null, name, detail);
    }

    String locator() {
      return pointer != null ? pointer : parameter;
    }

    /**
     * Converts {@code a.b[2].c} to {@code #/a/b/2/c}, escaping {@code ~} and {@code /} (RFC 6901).
     */
    static String toJsonPointer(String path) {
      StringBuilder pointer = new StringBuilder("#");
      if (path == null || path.isEmpty()) {
        return pointer.toString();
      }
      for (String segment : path.replace("[", ".").replace("]", "").split("\\.")) {
        if (!segment.isEmpty()) {
          pointer.append('/').append(segment.replace("~", "~0").replace("/", "~1"));
        }
      }
      return pointer.toString();
    }
  }

  /** Returns the exact bytes of {@code problem}, as sent to the client and stored for replay. */
  public byte[] toBytes(Problem problem) {
    return jsonMapper.writeValueAsBytes(problem);
  }

  /**
   * Returns a response for Spring MVC. The body is pre-serialised bytes with a preset content type,
   * so content negotiation can't change or reject it.
   *
   * @param headers extra headers to keep, e.g. {@code Allow} on a 405; may be empty
   */
  public ResponseEntity<Object> entity(Problem problem, HttpHeaders headers) {
    HttpHeaders out = new HttpHeaders();
    out.addAll(headers);
    out.setContentType(PROBLEM_JSON);
    return new ResponseEntity<>(toBytes(problem), out, problem.status());
  }

  /** Writes {@code problem} straight to a servlet response, for code outside Spring MVC. */
  public void write(HttpServletResponse response, Problem problem) throws IOException {
    byte[] body = toBytes(problem);
    response.setStatus(problem.status());
    response.setContentType(PROBLEM_JSON.toString());
    response.setContentLength(body.length);
    response.getOutputStream().write(body);
  }
}
