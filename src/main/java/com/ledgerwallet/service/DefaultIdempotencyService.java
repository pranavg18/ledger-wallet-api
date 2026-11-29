package com.ledgerwallet.service;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.repository.IdempotencyRecordAlreadyExistsException;
import com.ledgerwallet.repository.IdempotencyRepository;
import com.ledgerwallet.repository.IdempotencyRepository.IdempotencyRecord;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executes one idempotent operation and its stored response in a single READ COMMITTED transaction.
 */
@Service
public class DefaultIdempotencyService implements IdempotencyService {

  private static final String IN_PROGRESS_DETAIL =
      "A request with this Idempotency-Key is in progress.";
  private static final String REUSED_DETAIL =
      "This Idempotency-Key was already used for a different request.";

  private final IdempotencyRepository repository;
  private final Clock clock;
  private final StoredResponseRenderer responseRenderer;
  private final TransactionTemplate transaction;

  public DefaultIdempotencyService(
      IdempotencyRepository repository,
      PlatformTransactionManager transactionManager,
      Clock clock,
      StoredResponseRenderer responseRenderer) {
    this.repository = Objects.requireNonNull(repository, "repository");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.responseRenderer = Objects.requireNonNull(responseRenderer, "responseRenderer");
    this.transaction = new TransactionTemplate(transactionManager);
    transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @Override
  public Result execute(String key, byte[] fingerprint, Action action) {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(fingerprint, "fingerprint");
    Objects.requireNonNull(action, "action");
    if (fingerprint.length != 32) {
      throw new IllegalArgumentException("fingerprint must contain 32 bytes");
    }
    for (int attempt = 0; attempt < 2; attempt++) {
      try {
        return transaction.execute(
            status -> executeInTransaction(key, fingerprint, action, status));
      } catch (IdempotencyRecordAlreadyExistsException exception) {
        if (attempt == 1) {
          throw exception;
        }
      }
    }
    throw new IllegalStateException("unreachable idempotency retry state");
  }

  private Result executeInTransaction(
      String key, byte[] fingerprint, Action action, TransactionStatus status) {
    if (!repository.tryLock(key)) {
      throw new DomainException(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS, IN_PROGRESS_DETAIL);
    }

    Optional<IdempotencyRecord> prior = repository.findByKey(key);
    if (prior.isPresent()) {
      IdempotencyRecord stored = prior.orElseThrow();
      if (!MessageDigest.isEqual(stored.requestFingerprint(), fingerprint)) {
        throw new DomainException(ErrorCode.IDEMPOTENCY_KEY_REUSED, REUSED_DETAIL);
      }
      return new Result(
          new Response(
              stored.responseStatus(), stored.responseContentType(), stored.responseBody()),
          true);
    }

    Object savepoint = status.createSavepoint();
    Response response;
    boolean storedDomainRejection = false;
    try {
      response = Objects.requireNonNull(action.run(), "action response");
    } catch (DomainException exception) {
      if (!IdempotencyService.isStored(exception.code())) {
        throw exception;
      }
      status.rollbackToSavepoint(savepoint);
      status.releaseSavepoint(savepoint);
      response = Objects.requireNonNull(responseRenderer.render(exception), "rendered response");
      storedDomainRejection = true;
    }

    if (!storedDomainRejection && response.status() != 201) {
      status.rollbackToSavepoint(savepoint);
      status.releaseSavepoint(savepoint);
      if (response.status() >= 500) {
        status.setRollbackOnly();
      }
      return new Result(response, false);
    }
    if (!storedDomainRejection) {
      status.releaseSavepoint(savepoint);
    }

    Instant createdAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
    repository.insert(
        new IdempotencyRecord(
            key,
            fingerprint,
            response.status(),
            Objects.requireNonNull(response.contentType(), "response.contentType"),
            Objects.requireNonNull(response.body(), "response.body"),
            createdAt));
    return new Result(response, false);
  }
}
