package com.ledgerwallet.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.repository.IdempotencyRepository.IdempotencyRecord;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** PostgreSQL contract tests for the T3.2 repository (ADR-0007, FR-2.5 and FR-2.7). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
class JdbcIdempotencyRepositoryIT {

  @Autowired JdbcIdempotencyRepository repository;
  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager transactionManager;

  /** FR-2.5: transaction-level locks must never be acquired in autocommit mode. */
  @Test
  void rejectsAdvisoryLockOutsideAnActiveTransaction() {
    assertThatThrownBy(() -> repository.tryLock("no-transaction-" + UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("tryLock requires an active transaction");
  }

  /** FR-2.5: the advisory lock is transaction-scoped and a second transaction cannot acquire it. */
  @Test
  void advisoryLockIsOwnedByTheTransactionAndContendersDoNotWait() {
    assertThat(jdbc.queryForObject("SELECT current_user", String.class))
        .isEqualTo(TestcontainersConfiguration.APP_ROLE);
    String key = "lock-" + UUID.randomUUID();
    TransactionTemplate outer = new TransactionTemplate(transactionManager);
    TransactionTemplate contender = new TransactionTemplate(transactionManager);
    contender.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    Boolean firstLock =
        outer.execute(ignored -> {
          boolean acquired = repository.tryLock(key);
          assertThat(acquired).isTrue();
          Boolean contenderLock = contender.execute(nested -> repository.tryLock(key));
          assertThat(contenderLock).isFalse();
          return acquired;
        });

    Boolean lockAfterRelease = outer.execute(ignored -> repository.tryLock(key));
    assertThat(firstLock).isTrue();
    assertThat(lockAfterRelease).isTrue();
  }

  /** ADR-0007 §3, step 6: the runtime role sees the table's primary-key race backstop. */
  @Test
  void duplicateKeysFailOnTheIdempotencyPrimaryKey() {
    IdempotencyRecord record =
        record("duplicate-" + UUID.randomUUID(), Instant.parse("2026-11-29T12:00:00Z"));
    new TransactionTemplate(transactionManager)
        .execute(ignored -> {
          repository.insert(record);
          return null;
        });

    assertThatThrownBy(() -> repository.insert(record))
        .satisfies(thrown -> {
          PSQLException postgres = rootPostgresException(thrown);
          assertThat(postgres.getSQLState()).isEqualTo("23505");
          assertThat(postgres.getServerErrorMessage().getConstraint())
              .isEqualTo("idempotency_keys_pkey");
        });
  }

  /** FR-2.3: persistence preserves every status, fingerprint, content type and body field. */
  @Test
  void roundTripsEveryStoredField() {
    String key = "round-trip-" + UUID.randomUUID();
    byte[] fingerprint = new byte[32];
    fingerprint[3] = 42;
    IdempotencyRecord record =
        new IdempotencyRecord(
            key,
            fingerprint,
            422,
            "application/problem+json",
            "{\"exact\": \"body\"}",
            Instant.parse("2026-11-29T12:34:56.123456Z"));
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.execute(ignored -> {
      repository.insert(record);
      IdempotencyRecord stored = repository.findByKey(key).orElseThrow();
      assertThat(stored.key()).isEqualTo(key);
      assertThat(stored.requestFingerprint()).containsExactly(fingerprint);
      assertThat(stored.responseStatus()).isEqualTo(422);
      assertThat(stored.responseContentType()).isEqualTo("application/problem+json");
      assertThat(stored.responseBody()).isEqualTo("{\"exact\": \"body\"}");
      assertThat(stored.createdAt()).isEqualTo(record.createdAt());
      return null;
    });
  }

  /** FR-2.7: purge deletes rows strictly before the cutoff, preserving equality and newer rows. */
  @Test
  void purgeDeletesStrictlyBeforeTheCutoff() {
    Instant cutoff = Instant.parse("2026-11-29T12:00:00Z");
    String older = "purge-old-" + UUID.randomUUID();
    String exact = "purge-exact-" + UUID.randomUUID();
    String newer = "purge-new-" + UUID.randomUUID();
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.execute(ignored -> {
      repository.insert(record(older, cutoff.minusSeconds(1)));
      repository.insert(record(exact, cutoff));
      repository.insert(record(newer, cutoff.plusSeconds(1)));
      assertThat(repository.deleteOlderThan(cutoff)).isEqualTo(1);
      assertThat(repository.findByKey(older)).isEmpty();
      assertThat(repository.findByKey(exact)).isPresent();
      assertThat(repository.findByKey(newer)).isPresent();
      return null;
    });
  }

  private static IdempotencyRecord record(String key, Instant createdAt) {
    return new IdempotencyRecord(key, new byte[32], 201, "application/json", "{}", createdAt);
  }

  private static PSQLException rootPostgresException(Throwable thrown) {
    for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
      if (cause instanceof PSQLException postgres) {
        return postgres;
      }
    }
    throw new AssertionError("Expected a PostgreSQL exception", thrown);
  }
}
