package com.ledgerwallet.api;

import com.ledgerwallet.api.ProblemResponseWriter.Problem;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Guards the admin endpoints with {@code X-Admin-Token} (ADR-0011, NFR-SEC-4, BR-5).
 *
 * <p>Every request whose path is under {@code /api/v1/admin/} or {@code
 * /api/v1/transactions/{id}/reversals}, <em>whatever its method</em>, must carry exactly one {@code
 * X-Admin-Token} header equal to {@code ADMIN_TOKEN}. Otherwise it gets 401 {@code
 * ADMIN_TOKEN_INVALID} before anything else runs: no body is read, no {@code Idempotency-Key} is
 * checked and no transaction starts (FR-4.2). Paths are matched with the same {@link PathPattern}
 * rules the router uses, so a trailing slash, a {@code ;param} or a percent-encoded segment can't
 * slip past.
 *
 * <p>The comparison hashes both sides with SHA-256 and compares the digests with {@link
 * MessageDigest#isEqual}, so timing reveals neither the token's content nor its length. If {@code
 * ADMIN_TOKEN} is unset or empty, every admin request is rejected (fail closed). The token is never
 * logged.
 */
public final class AdminTokenFilter extends OncePerRequestFilter {

  /** The request header carrying the token. */
  public static final String HEADER = "X-Admin-Token";

  /** The challenge RFC 9110 §15.5.2 requires on every 401. */
  static final String CHALLENGE = "AdminToken realm=\"ledger-admin\"";

  static final String DETAIL = "A valid X-Admin-Token header is required.";

  private static final Logger LOG = LoggerFactory.getLogger(AdminTokenFilter.class);

  private static final List<PathPattern> ADMIN_PATHS =
      List.of(
          PathPatternParser.defaultInstance.parse("/api/v1/admin/**"),
          PathPatternParser.defaultInstance.parse("/api/v1/transactions/*/reversals/**"));

  private final byte[] expectedDigest;
  private final ProblemResponseWriter writer;

  /**
   * Creates the filter.
   *
   * @param adminToken the configured {@code ADMIN_TOKEN}; {@code null} or empty rejects every admin
   *     request
   */
  public AdminTokenFilter(String adminToken, ProblemResponseWriter writer) {
    this.writer = writer;
    if (adminToken == null || adminToken.isEmpty()) {
      LOG.warn("ADMIN_TOKEN is not set: every admin request will be rejected with 401");
      this.expectedDigest = null;
    } else {
      this.expectedDigest = sha256(adminToken);
    }
  }

  /** Returns whether the request targets an admin endpoint, for any method. */
  static boolean isAdminPath(HttpServletRequest request) {
    PathContainer path =
        RequestPath.parse(request.getRequestURI(), request.getContextPath())
            .pathWithinApplication();
    for (PathPattern pattern : ADMIN_PATHS) {
      if (pattern.matches(path)) {
        return true;
      }
    }
    return false;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (!isAdminPath(request) || isAuthorized(request)) {
      chain.doFilter(request, response);
      return;
    }
    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, CHALLENGE);
    writer.write(response, Problem.of(ProblemType.ADMIN_TOKEN_INVALID, DETAIL, List.of()));
  }

  private boolean isAuthorized(HttpServletRequest request) {
    if (expectedDigest == null) {
      return false;
    }
    List<String> values = Collections.list(request.getHeaders(HEADER));
    if (values.size() != 1) {
      return false;
    }
    return MessageDigest.isEqual(expectedDigest, sha256(values.get(0)));
  }

  private static byte[] sha256(String value) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      // Every Java platform must support SHA-256, so this means a broken JDK.
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }
}
