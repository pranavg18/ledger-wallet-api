package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.repository.IdempotencyRecordAlreadyExistsException;
import com.ledgerwallet.repository.IdempotencyRepository;
import com.ledgerwallet.repository.IdempotencyRepository.IdempotencyRecord;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

/** Service-level idempotency outcomes and rollback behavior (FR-2.3 to FR-2.6, NFR-REL-1). */
class DefaultIdempotencyServiceTest {

  private static final byte[] FINGERPRINT = new byte[32];
  private final IdempotencyRepository repository = mock(IdempotencyRepository.class);
  private final PlatformTransactionManager transactionManager =
      mock(PlatformTransactionManager.class);
  private final TransactionStatus status = mock(TransactionStatus.class);
  private final StoredResponseRenderer renderer = mock(StoredResponseRenderer.class);
  private DefaultIdempotencyService service;

  @BeforeEach
  void setUp() {
    when(transactionManager.getTransaction(any())).thenReturn(status);
    when(repository.tryLock("key-1")).thenReturn(true);
    when(repository.findByKey("key-1")).thenReturn(Optional.empty());
    service =
        new DefaultIdempotencyService(
            repository,
            transactionManager,
            Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneOffset.UTC),
            renderer);
  }

  /** FR-2.6: a successful first response is stored with the exact body and request fingerprint. */
  @Test
  void executesAndStoresSuccessfulResponse() {
    IdempotencyService.Response response =
        new IdempotencyService.Response(201, "application/json", "{\"id\":1}");

    IdempotencyService.Result result = service.execute("key-1", FINGERPRINT, () -> response);

    assertThat(result).isEqualTo(new IdempotencyService.Result(response, false));
    verify(repository)
        .insert(
            argThat(stored ->
                stored.key().equals("key-1")
                    && java.util.Arrays.equals(stored.requestFingerprint(), FINGERPRINT)
                    && stored.responseStatus() == 201
                    && stored.responseContentType().equals("application/json")
                    && stored.responseBody().equals("{\"id\":1}")
                    && stored.createdAt().equals(Instant.parse("2026-11-29T12:00:00Z"))));
  }

  /** FR-2.3: a matching retry replays the stored response without invoking its action. */
  @Test
  void replaysMatchingStoredResponseWithoutRunningAction() {
    IdempotencyService.Response response =
        new IdempotencyService.Response(201, "application/json", "exact");
    when(repository.findByKey("key-1"))
        .thenReturn(
            Optional.of(
                new IdempotencyRecord(
                    "key-1", FINGERPRINT, 201, "application/json", "exact", Instant.EPOCH)));

    IdempotencyService.Result result =
        service.execute(
            "key-1",
            FINGERPRINT,
            () -> {
              throw new AssertionError("action must not run");
            });

    assertThat(result).isEqualTo(new IdempotencyService.Result(response, true));
    verify(repository, never()).insert(any());
  }

  /** FR-2.4: reusing a key with another fingerprint returns 422 and inserts nothing. */
  @Test
  void rejectsKeyReuseWithDifferentFingerprint() {
    byte[] otherFingerprint = new byte[32];
    otherFingerprint[0] = 1;
    when(repository.findByKey("key-1"))
        .thenReturn(
            Optional.of(
                new IdempotencyRecord(
                    "key-1", otherFingerprint, 201, "application/json", "x", Instant.EPOCH)));

    assertThatThrownBy(() -> service.execute("key-1", FINGERPRINT, () -> null))
        .isInstanceOf(DomainException.class)
        .extracting(exception -> ((DomainException) exception).code())
        .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED);
    verify(repository, never()).insert(any());
  }

  /** FR-2.5: an in-flight key returns a conflict before reading or writing a record. */
  @Test
  void returnsInProgressWhenKeyLockIsBusy() {
    when(repository.tryLock("key-1")).thenReturn(false);

    assertThatThrownBy(() -> service.execute("key-1", FINGERPRINT, () -> null))
        .isInstanceOf(DomainException.class)
        .extracting(exception -> ((DomainException) exception).code())
        .isEqualTo(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS);
    verify(repository, never()).findByKey("key-1");
  }

  /** FR-2.6: a returned business status alone is not a storable domain rejection. */
  @ParameterizedTest
  @ValueSource(ints = {404, 409, 422})
  void doesNotStoreBusinessStatusReturnedByAction(int responseStatus) {
    IdempotencyService.Response response =
        new IdempotencyService.Response(responseStatus, "application/problem+json", "problem");

    IdempotencyService.Result result = service.execute("key-1", FINGERPRINT, () -> response);

    assertThat(result.response()).isEqualTo(response);
    assertThat(result.replayed()).isFalse();
    verify(status).rollbackToSavepoint(any());
    verify(repository, never()).insert(any());
  }

  /** FR-2.6: each allowed outcome status can be stored as the completed response. */
  @ParameterizedTest
  @ValueSource(ints = {201})
  void storesSuccessfulCreatedOutcome(int responseStatus) {
    IdempotencyService.Response response =
        new IdempotencyService.Response(responseStatus, "application/problem+json", "body");

    assertThat(service.execute("key-1", FINGERPRINT, () -> response).response())
        .isEqualTo(response);

    verify(repository).insert(any());
  }

  /** ADR-0007 §3, step 6: a rare primary-key conflict retries once and replays the winner. */
  @Test
  void retriesOnceAfterConcurrentRecordInsertAndThenReplays() {
    IdempotencyService.Response response =
        new IdempotencyService.Response(201, "application/json", "winner");
    when(repository.findByKey("key-1"))
        .thenReturn(
            Optional.empty(),
            Optional.of(
                new IdempotencyRecord(
                    "key-1", FINGERPRINT, 201, "application/json", "winner", Instant.EPOCH)));
    doThrow(new IdempotencyRecordAlreadyExistsException(null)).when(repository).insert(any());
    AtomicInteger actionCount = new AtomicInteger();

    IdempotencyService.Result result =
        service.execute(
            "key-1",
            FINGERPRINT,
            () -> {
              actionCount.incrementAndGet();
              return new IdempotencyService.Response(201, "application/json", "loser");
            });

    assertThat(result).isEqualTo(new IdempotencyService.Result(response, true));
    assertThat(actionCount).hasValue(1);
    verify(transactionManager, org.mockito.Mockito.times(2)).getTransaction(any());
    verify(repository).insert(any());
  }

  /** FR-2.6: a thrown stored business error is rendered, then stored after its writes roll back. */
  @Test
  void rollsBackAndStoresRenderedBusinessException() {
    DomainException rejection =
        new DomainException(ErrorCode.INSUFFICIENT_FUNDS, "Insufficient funds.");
    IdempotencyService.Response rendered =
        new IdempotencyService.Response(422, "application/problem+json", "exact-problem");
    when(renderer.render(rejection)).thenReturn(rendered);

    IdempotencyService.Result result =
        service.execute(
            "key-1",
            FINGERPRINT,
            () -> {
              throw rejection;
            });

    assertThat(result).isEqualTo(new IdempotencyService.Result(rendered, false));
    verify(status).rollbackToSavepoint(any());
    verify(status).releaseSavepoint(any());
    verify(renderer).render(rejection);
    verify(repository)
        .insert(
            argThat(stored ->
                stored.responseStatus() == 422
                    && stored.responseContentType().equals("application/problem+json")
                    && stored.responseBody().equals("exact-problem")));
  }

  /** FR-2.4/FR-2.5: protocol errors thrown by the action are never rendered or stored. */
  @Test
  void propagatesUnstoredProtocolExceptionWithoutRenderingOrStoring() {
    DomainException protocolFailure =
        new DomainException(ErrorCode.IDEMPOTENCY_KEY_REUSED, "Key reused.");

    assertThatThrownBy(() ->
            service.execute(
                "key-1",
                FINGERPRINT,
                () -> {
                  throw protocolFailure;
                }))
        .isSameAs(protocolFailure);

    verify(transactionManager).rollback(status);
    verify(renderer, never()).render(any());
    verify(repository, never()).insert(any());
  }

  /** NFR-REL-1: an unexpected action failure rolls back the entire transaction. */
  @Test
  void rollsBackWholeTransactionWhenActionFails() {
    assertThatThrownBy(() ->
            service.execute(
                "key-1",
                FINGERPRINT,
                () -> {
                  throw new IllegalStateException("failure");
                }))
        .isInstanceOf(IllegalStateException.class);

    verify(transactionManager).rollback(status);
    verify(repository, never()).insert(any());
  }

  /** FR-2.6: non-cacheable 400, 401 and 5xx responses are returned without storing a record. */
  @ParameterizedTest
  @ValueSource(ints = {400, 401, 500})
  void rejectsNonCacheableResponsesAndRollsBack(int responseStatus) {
    IdempotencyService.Response response =
        new IdempotencyService.Response(responseStatus, "application/problem+json", "x");

    assertThat(service.execute("key-1", FINGERPRINT, () -> response).response())
        .isEqualTo(response);

    verify(status).rollbackToSavepoint(any());
    if (responseStatus >= 500) {
      verify(status).setRollbackOnly();
    } else {
      verify(status, never()).setRollbackOnly();
    }
    verify(repository, never()).insert(any());
  }
}
