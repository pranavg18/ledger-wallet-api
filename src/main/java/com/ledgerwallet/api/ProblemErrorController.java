package com.ledgerwallet.api;

import com.ledgerwallet.api.ProblemResponseWriter.Problem;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Replaces Spring Boot's default {@code /error} JSON with a catalogued problem (ADR-0010 §6).
 *
 * <p>The servlet container forwards here for errors that never reach Spring MVC's exception
 * handling, such as an exception thrown in a filter, or a request the container itself rejects.
 * Registering an {@link ErrorController} bean switches off Boot's {@code BasicErrorController}.
 */
@RestController
public class ProblemErrorController implements ErrorController {

  private static final Logger LOG = LoggerFactory.getLogger(ProblemErrorController.class);

  private final ProblemResponseWriter writer;

  public ProblemErrorController(ProblemResponseWriter writer) {
    this.writer = writer;
  }

  @RequestMapping("${server.error.path:${error.path:/error}}")
  public ResponseEntity<Object> error(HttpServletRequest request) {
    Object status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
    if (!(status instanceof Integer code)) {
      // A client called /error directly; there is no error to report.
      return writer.entity(
          Problem.of(ProblemType.NOT_FOUND, "No resource exists at this path.", List.of()),
          new HttpHeaders());
    }
    ProblemType type =
        switch (code) {
          case 404 -> ProblemType.NOT_FOUND;
          case 405 -> ProblemType.METHOD_NOT_ALLOWED;
          case 406 -> ProblemType.NOT_ACCEPTABLE;
          case 415 -> ProblemType.UNSUPPORTED_MEDIA_TYPE;
          default ->
              code >= 400 && code < 500
                  ? ProblemType.VALIDATION_FAILED
                  : ProblemType.INTERNAL_ERROR;
        };
    if (type == ProblemType.INTERNAL_ERROR) {
      LOG.error(
          "Unexpected error outside Spring MVC",
          (Throwable) request.getAttribute(RequestDispatcher.ERROR_EXCEPTION));
    }
    String detail =
        switch (type) {
          case NOT_FOUND -> "No resource exists at this path.";
          case INTERNAL_ERROR -> GlobalExceptionHandler.INTERNAL_DETAIL;
          default -> "The request is not valid.";
        };
    return writer.entity(Problem.of(type, detail, List.of()), new HttpHeaders());
  }
}
