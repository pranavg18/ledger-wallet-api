package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** Admin endpoints need exactly one matching X-Admin-Token (NFR-SEC-4, BR-5, ADR-0011). */
class AdminTokenFilterTest {

  private static final String TOKEN = "unit-test-admin-token";
  private static final String RECONCILIATION = "/api/v1/admin/reconciliation";
  private static final String REVERSAL =
      "/api/v1/transactions/0193b2a4-7c1e-7a10-8000-0000000000aa/reversals";

  private final ProblemResponseWriter writer =
      new ProblemResponseWriter(JsonMapper.builder().build());

  /** NFR-SEC-4: a request with the right token reaches the rest of the chain. */
  @Test
  void letsTheCorrectTokenThrough() throws Exception {
    MockHttpServletRequest request = request("GET", RECONCILIATION);
    request.addHeader(AdminTokenFilter.HEADER, TOKEN);

    assertThat(run(new AdminTokenFilter(TOKEN, writer), request).passed).isTrue();
  }

  /** NFR-SEC-4, RFC 9110 §15.5.2: no token gives a 401 problem with a challenge. */
  @Test
  void rejectsAMissingTokenWithAProblemAndAChallenge() throws Exception {
    Result result = run(new AdminTokenFilter(TOKEN, writer), request("GET", RECONCILIATION));

    assertThat(result.passed).isFalse();
    assertThat(result.response.getStatus()).isEqualTo(401);
    assertThat(result.response.getContentType()).isEqualTo("application/problem+json");
    assertThat(result.response.getHeader(HttpHeaders.WWW_AUTHENTICATE))
        .isEqualTo(AdminTokenFilter.CHALLENGE);
    assertThat(result.response.getContentAsString())
        .contains("\"code\":\"ADMIN_TOKEN_INVALID\"")
        .contains(AdminTokenFilter.DETAIL)
        .doesNotContain(TOKEN);
  }

  /** NFR-SEC-4: a wrong token, an empty one, or the right one with different case all fail. */
  @ParameterizedTest
  @ValueSource(strings = {"wrong", "", "UNIT-TEST-ADMIN-TOKEN", "unit-test-admin-token "})
  void rejectsAWrongToken(String sent) throws Exception {
    MockHttpServletRequest request = request("GET", RECONCILIATION);
    request.addHeader(AdminTokenFilter.HEADER, sent);

    assertThat(run(new AdminTokenFilter(TOKEN, writer), request).response.getStatus())
        .isEqualTo(401);
  }

  /** ADR-0011 §3: two X-Admin-Token headers are rejected, even if one of them is right. */
  @Test
  void rejectsARepeatedHeader() throws Exception {
    MockHttpServletRequest request = request("GET", RECONCILIATION);
    request.addHeader(AdminTokenFilter.HEADER, TOKEN);
    request.addHeader(AdminTokenFilter.HEADER, TOKEN);

    assertThat(run(new AdminTokenFilter(TOKEN, writer), request).passed).isFalse();
  }

  /** NFR-SEC-4: with ADMIN_TOKEN unset or empty, every admin request fails (fail closed). */
  @Test
  void rejectsEverythingWhenTheTokenIsNotConfigured() throws Exception {
    for (String configured : new String[] {null, ""}) {
      MockHttpServletRequest request = request("GET", RECONCILIATION);
      request.addHeader(AdminTokenFilter.HEADER, "");

      assertThat(run(new AdminTokenFilter(configured, writer), request).response.getStatus())
          .isEqualTo(401);
    }
  }

  /** ADR-0011 §1, OWASP API5: both admin routes are guarded for every method. */
  @ParameterizedTest
  @ValueSource(strings = {"GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"})
  void guardsBothRoutesForEveryMethod(String method) throws Exception {
    AdminTokenFilter filter = new AdminTokenFilter(TOKEN, writer);

    assertThat(run(filter, request(method, RECONCILIATION)).response.getStatus()).isEqualTo(401);
    assertThat(run(filter, request(method, REVERSAL)).response.getStatus()).isEqualTo(401);
  }

  /** ADR-0011 §1: path shapes that could dodge a naive prefix check are still admin paths. */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "/api/v1/admin",
        "/api/v1/admin/",
        "/api/v1/admin/reconciliation/",
        "/api/v1/admin;x=1/reconciliation",
        "/api/v1/admin/reconciliation;jsessionid=abc",
        "/api/v1/%61dmin/reconciliation",
        "/api/v1/transactions/abc/reversals/",
        "/api/v1/transactions/abc/reversals/extra"
      })
  void treatsTrickyAdminPathShapesAsAdmin(String path) {
    assertThat(AdminTokenFilter.isAdminPath(request("GET", path))).as(path).isTrue();
  }

  /** ADR-0011 §1: client endpoints and look-alikes need no token. */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "/api/v1/wallets/abc",
        "/api/v1/transactions/abc",
        "/api/v1/transfers",
        "/api/v1/administrator",
        "/api/v1/transactions/abc/reversalsx",
        "/actuator/health"
      })
  void leavesClientPathsAlone(String path) throws Exception {
    assertThat(AdminTokenFilter.isAdminPath(request("GET", path))).as(path).isFalse();
    assertThat(run(new AdminTokenFilter(TOKEN, writer), request("GET", path)).passed).isTrue();
  }

  /** ADR-0011 §1: paths are matched within the application, after any context path. */
  @Test
  void matchesAfterTheContextPath() {
    MockHttpServletRequest request = request("GET", "/ctx" + RECONCILIATION);
    request.setContextPath("/ctx");

    assertThat(AdminTokenFilter.isAdminPath(request)).isTrue();
  }

  /** FR-4.2: a reversal with no token and no Idempotency-Key gets 401, not a 400. */
  @Test
  void rejectsAReversalBeforeAnyOtherCheck() throws Exception {
    MockHttpServletRequest request = request("POST", REVERSAL);
    request.setContentType("application/json");
    request.setContent("not even json".getBytes());

    assertThat(run(new AdminTokenFilter(TOKEN, writer), request).response.getStatus())
        .isEqualTo(401);
  }

  private static MockHttpServletRequest request(String method, String uri) {
    return new MockHttpServletRequest(method, uri);
  }

  private static Result run(AdminTokenFilter filter, MockHttpServletRequest request)
      throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    AtomicBoolean passed = new AtomicBoolean();
    FilterChain chain = (req, res) -> passed.set(true);
    filter.doFilter(request, response, chain);
    return new Result(passed.get(), response);
  }

  private record Result(boolean passed, MockHttpServletResponse response) {}
}
