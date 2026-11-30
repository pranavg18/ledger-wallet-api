package com.ledgerwallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * FR-2.2: reject missing or malformed idempotency headers before a money-moving controller runs.
 */
class IdempotencyKeyInterceptorTest {

  private final IdempotencyKeyInterceptor interceptor =
      new IdempotencyKeyInterceptor(new ProblemResponseWriter(JsonMapper.builder().build()));

  /** FR-2.2: a missing key returns the published 400 problem before the controller runs. */
  @Test
  void rejectsAMissingHeaderWithItsPublishedProblem() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    boolean allowed = interceptor.preHandle(request(), response, new Object());

    assertThat(allowed).isFalse();
    assertThat(response.getStatus()).isEqualTo(400);
    assertThat(response.getContentAsString()).contains("\"code\":\"IDEMPOTENCY_KEY_MISSING\"");
  }

  /** FR-2.2: repeated key headers are rejected as invalid rather than combined. */
  @Test
  void rejectsRepeatedHeadersAsInvalid() throws Exception {
    MockHttpServletRequest request = request();
    request.addHeader(IdempotencyKeyInterceptor.HEADER, "key");
    request.addHeader(IdempotencyKeyInterceptor.HEADER, "key");
    MockHttpServletResponse response = new MockHttpServletResponse();

    boolean allowed = interceptor.preHandle(request, response, new Object());

    assertThat(allowed).isFalse();
    assertThat(response.getStatus()).isEqualTo(400);
    assertThat(response.getContentAsString()).contains("\"code\":\"IDEMPOTENCY_KEY_INVALID\"");
  }

  /** FR-2.2: a single valid key is exposed to the money-moving controller. */
  @Test
  void storesAValidKeyAsARequestAttribute() throws Exception {
    MockHttpServletRequest request = request();
    request.addHeader(IdempotencyKeyInterceptor.HEADER, "valid key");
    MockHttpServletResponse response = new MockHttpServletResponse();

    boolean allowed = interceptor.preHandle(request, response, new Object());

    assertThat(allowed).isTrue();
    assertThat(request.getAttribute(IdempotencyKeyInterceptor.REQUEST_ATTRIBUTE))
        .isEqualTo("valid key");
  }

  private static MockHttpServletRequest request() {
    return new MockHttpServletRequest("POST", "/api/v1/transfers");
  }
}
