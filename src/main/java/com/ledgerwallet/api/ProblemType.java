package com.ledgerwallet.api;

import com.ledgerwallet.domain.ErrorCode;
import java.util.Locale;
import org.springframework.http.HttpStatus;

/**
 * The full error catalogue of ADR-0010 §2: every published {@code code} with its HTTP status, title
 * and problem {@code type}.
 *
 * <p>The 14 service-facing codes come from {@link ErrorCode} through {@link #of(ErrorCode)}. The
 * other 8 are raised only in {@code api}, by the {@code Idempotency-Key} interceptor, the admin
 * token filter and the exception handler. Constant names are the published codes and must not
 * change (NFR-USE-1). Adding one means amending ADR-0010 and {@code docs/openapi.yaml} in the same
 * PR.
 */
public enum ProblemType {
  VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Request validation failed"),
  IDEMPOTENCY_KEY_MISSING(HttpStatus.BAD_REQUEST, "Idempotency-Key header is missing"),
  IDEMPOTENCY_KEY_INVALID(HttpStatus.BAD_REQUEST, "Idempotency-Key header is invalid"),
  ADMIN_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "Admin token is missing or invalid"),
  USER_NOT_FOUND(HttpStatus.NOT_FOUND, "User not found"),
  WALLET_NOT_FOUND(HttpStatus.NOT_FOUND, "Wallet not found"),
  TRANSACTION_NOT_FOUND(HttpStatus.NOT_FOUND, "Transaction not found"),
  NOT_FOUND(HttpStatus.NOT_FOUND, "Resource not found"),
  METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed"),
  NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "Not acceptable"),
  UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type"),
  EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "Email already exists"),
  WALLET_ALREADY_EXISTS(HttpStatus.CONFLICT, "Wallet already exists"),
  ALREADY_REVERSED(HttpStatus.CONFLICT, "Transaction already reversed"),
  IDEMPOTENCY_REQUEST_IN_PROGRESS(HttpStatus.CONFLICT, "Request with this key is in progress"),
  SAME_WALLET(HttpStatus.UNPROCESSABLE_CONTENT, "Source and destination are the same"),
  CURRENCY_MISMATCH(HttpStatus.UNPROCESSABLE_CONTENT, "Currency does not match the wallet"),
  INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_CONTENT, "Insufficient funds"),
  CANNOT_REVERSE_REVERSAL(HttpStatus.UNPROCESSABLE_CONTENT, "A reversal cannot be reversed"),
  IDEMPOTENCY_KEY_REUSED(
      HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency-Key reused with a different request"),
  INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error"),
  CONCURRENCY_RETRY_EXHAUSTED(HttpStatus.SERVICE_UNAVAILABLE, "Concurrency retries exhausted");

  private final HttpStatus status;
  private final String title;

  ProblemType(HttpStatus status, String title) {
    this.status = status;
    this.title = title;
  }

  /**
   * Maps a service-facing code to its problem type. The switch has no {@code default}, so a new
   * {@link ErrorCode} without a mapping doesn't compile.
   */
  public static ProblemType of(ErrorCode code) {
    return switch (code) {
      case VALIDATION_FAILED -> VALIDATION_FAILED;
      case USER_NOT_FOUND -> USER_NOT_FOUND;
      case WALLET_NOT_FOUND -> WALLET_NOT_FOUND;
      case TRANSACTION_NOT_FOUND -> TRANSACTION_NOT_FOUND;
      case EMAIL_ALREADY_EXISTS -> EMAIL_ALREADY_EXISTS;
      case WALLET_ALREADY_EXISTS -> WALLET_ALREADY_EXISTS;
      case ALREADY_REVERSED -> ALREADY_REVERSED;
      case IDEMPOTENCY_REQUEST_IN_PROGRESS -> IDEMPOTENCY_REQUEST_IN_PROGRESS;
      case SAME_WALLET -> SAME_WALLET;
      case CURRENCY_MISMATCH -> CURRENCY_MISMATCH;
      case INSUFFICIENT_FUNDS -> INSUFFICIENT_FUNDS;
      case CANNOT_REVERSE_REVERSAL -> CANNOT_REVERSE_REVERSAL;
      case IDEMPOTENCY_KEY_REUSED -> IDEMPOTENCY_KEY_REUSED;
      case CONCURRENCY_RETRY_EXHAUSTED -> CONCURRENCY_RETRY_EXHAUSTED;
    };
  }

  /** Returns the published {@code code}, e.g. {@code INSUFFICIENT_FUNDS}. */
  public String code() {
    return name();
  }

  /** Returns the HTTP status, which is also the problem's {@code status} member. */
  public HttpStatus status() {
    return status;
  }

  /** Returns the fixed {@code title} (RFC 9457 §3.1.3). */
  public String title() {
    return title;
  }

  /** Returns the problem {@code type}, e.g. {@code /problems/insufficient-funds} (ADR-0010 §1). */
  public String type() {
    return "/problems/" + name().toLowerCase(Locale.ROOT).replace('_', '-');
  }
}
