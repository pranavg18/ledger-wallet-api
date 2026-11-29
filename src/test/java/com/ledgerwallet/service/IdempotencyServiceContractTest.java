package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.domain.ErrorCode;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Contract tests for idempotency response storage (FR-2.3, FR-2.6, TQ-1). */
class IdempotencyServiceContractTest {

  @Test
  void storesOnlyCataloguedBusinessRejections() {
    assertThat(Arrays.stream(ErrorCode.values()).filter(IdempotencyService::isStored).toList())
        .containsExactlyInAnyOrder(
            ErrorCode.USER_NOT_FOUND,
            ErrorCode.WALLET_NOT_FOUND,
            ErrorCode.TRANSACTION_NOT_FOUND,
            ErrorCode.EMAIL_ALREADY_EXISTS,
            ErrorCode.WALLET_ALREADY_EXISTS,
            ErrorCode.ALREADY_REVERSED,
            ErrorCode.SAME_WALLET,
            ErrorCode.CURRENCY_MISMATCH,
            ErrorCode.INSUFFICIENT_FUNDS,
            ErrorCode.CANNOT_REVERSE_REVERSAL);
  }

  @Test
  void validatesStoredResponseFields() {
    assertThatThrownBy(() -> new IdempotencyService.Response(99, "application/json", "{}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new IdempotencyService.Response(600, "application/json", "{}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new IdempotencyService.Response(201, null, "{}"))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new IdempotencyService.Response(201, "application/json", null))
        .isInstanceOf(NullPointerException.class);
  }
}
