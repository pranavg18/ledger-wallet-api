package com.ledgerwallet.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a money-moving operation that runs once per {@code Idempotency-Key} (FR-2.2 to FR-2.6).
 * {@link ProblemResponsesOpenApi} documents the required header, and the {@code
 * Idempotent-Replayed} header on each response status a replay can return, so the generated
 * description matches {@code docs/openapi.yaml} (ADR-0012, NFR-DOC-1).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@interface IdempotentOperation {

  /** The statuses a replay can return: the 201 and every stored business rejection (FR-2.6). */
  int[] replayableStatuses();
}
