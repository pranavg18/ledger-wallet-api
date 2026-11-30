package com.ledgerwallet.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The problem responses an operation can return, from the ADR-0010 catalogue. {@link
 * ProblemResponsesOpenApi} turns them into the operation's documented error responses, so the
 * generated description matches {@code docs/openapi.yaml} (ADR-0012, NFR-DOC-1).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@interface ProblemResponses {

  /** Every problem the operation can return; types that share a status share one response. */
  ProblemType[] value();
}
