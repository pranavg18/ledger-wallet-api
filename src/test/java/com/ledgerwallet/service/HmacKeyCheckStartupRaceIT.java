package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.ledgerwallet.TestcontainersConfiguration;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.LedgerMetadataRepository;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Regression for #105: two instances with the same key start at once on a new ledger (FR-4.6,
 * ADR-0008 §5).
 *
 * <p>Gets its own Spring context and fresh, empty database (the property below appears nowhere
 * else), because the key check row and the entry it writes can never be removed.
 *
 * <p>This context's own startup has already stored {@code hmac_key_check} for the configured key
 * ({@code HmacKeyCheckConfiguration}), and that row can't be removed. So the two instances here
 * race on a fresh, unique row name instead, which {@link DelegatingMetadata} maps the key check to.
 * The verifier can't tell the difference.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "ledger.test-database=hmac-key-check-startup-race")
class HmacKeyCheckStartupRaceIT {

  private static final Instant NOW = Instant.parse("2026-11-29T10:15:30.123456Z");
  private static final HmacSha256EntryHasher HASHER =
      new HmacSha256EntryHasher("startup-race-it-key".getBytes(StandardCharsets.UTF_8));

  /** The row the two instances race on, in place of {@code hmac_key_check}. */
  private static final String KEY_CHECK_ROW = "it-race-key-check-" + UUID.randomUUID();

  @Autowired LedgerMetadataRepository metadata;
  @Autowired PostgreSQLContainer postgres;

  /**
   * #105: instance A reads no key check. Before A checks for entries, instance B, on its own
   * connection, stores the same key check and commits the first entry. A must still start.
   */
  @Test
  void startsWhenAnotherInstanceStoresTheSameKeyAndPostsBetweenTheChecks() {
    assertThat(metadata.ledgerHasEntries()).as("this context has its own empty ledger").isFalse();
    assertThat(metadata.find(KEY_CHECK_ROW)).isEmpty();
    LedgerMetadataRepository instanceA =
        new DelegatingMetadata(metadata) {
          @Override
          public boolean ledgerHasEntries() {
            otherInstanceStartsAndPosts(HASHER.mac(HmacKeyVerifier.KEY_CHECK_MESSAGE));
            return super.ledgerHasEntries();
          }
        };

    assertThatCode(() -> new HmacKeyVerifier(instanceA, HASHER).verify(NOW))
        .doesNotThrowAnyException();
    assertThat(metadata.ledgerHasEntries()).isTrue();
  }

  /** Instance B: stores its key check, then commits one entry, each on autocommit as ledger_app. */
  private void otherInstanceStartsAndPosts(byte[] keyCheck) {
    UUID tx = UUID.randomUUID();
    OffsetDateTime at = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);
    try (Connection b =
        DriverManager.getConnection(
            postgres.getJdbcUrl(),
            TestcontainersConfiguration.APP_ROLE,
            TestcontainersConfiguration.APP_ROLE)) {
      try (PreparedStatement p =
          b.prepareStatement(
              "INSERT INTO ledger_metadata (name, value, created_at) VALUES (?, ?, ?)")) {
        p.setString(1, KEY_CHECK_ROW);
        p.setBytes(2, keyCheck);
        p.setObject(3, at);
        p.executeUpdate();
      }
      // Post on the INR system account that SystemAccountInitializer created at startup (FR-1.7).
      UUID wallet;
      try (PreparedStatement p =
              b.prepareStatement(
                  "SELECT id FROM wallets WHERE user_id IS NULL AND currency = 'INR'");
          java.sql.ResultSet rs = p.executeQuery()) {
        if (!rs.next()) {
          throw new IllegalStateException(
              "no INR system account; SystemAccountInitializer should have created it (FR-1.7)");
        }
        wallet = rs.getObject(1, UUID.class);
      }
      try (PreparedStatement p =
          b.prepareStatement("UPDATE wallets SET balance_minor = 5 WHERE id = ?")) {
        p.setObject(1, wallet);
        p.executeUpdate();
      }
      try (PreparedStatement p =
          b.prepareStatement(
              "INSERT INTO ledger_transactions (id, type, idempotency_key, created_at)"
                  + " VALUES (?, 'DEPOSIT', ?, ?)")) {
        p.setObject(1, tx);
        p.setString(2, "startup-race-" + tx);
        p.setObject(3, at);
        p.executeUpdate();
      }
      try (PreparedStatement p =
          b.prepareStatement(
              "INSERT INTO ledger_entries (id, transaction_id, wallet_id, currency, amount_minor,"
                  + " seq, hmac) VALUES (?, ?, ?, 'INR', 5, 1, ?)")) {
        p.setObject(1, UUID.randomUUID());
        p.setObject(2, tx);
        p.setObject(3, wallet);
        p.setBytes(4, new byte[32]);
        p.executeUpdate();
      }
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Forwards every call, with {@code hmac_key_check} renamed to {@link #KEY_CHECK_ROW}, so a test
   * can override one.
   */
  private static class DelegatingMetadata implements LedgerMetadataRepository {
    private final LedgerMetadataRepository delegate;

    DelegatingMetadata(LedgerMetadataRepository delegate) {
      this.delegate = delegate;
    }

    @Override
    public Optional<byte[]> find(String name) {
      return delegate.find(renamed(name));
    }

    @Override
    public void insertIfAbsent(String name, byte[] value, Instant createdAt) {
      delegate.insertIfAbsent(renamed(name), value, createdAt);
    }

    @Override
    public boolean ledgerHasEntries() {
      return delegate.ledgerHasEntries();
    }

    private static String renamed(String name) {
      return HMAC_KEY_CHECK.equals(name) ? KEY_CHECK_ROW : name;
    }
  }
}
