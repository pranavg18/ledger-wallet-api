package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.LedgerMetadataRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The startup key check follows ADR-0008 §5 exactly (FR-4.6, NFR-SEC-3). */
class HmacKeyVerifierTest {

  private static final Instant NOW = Instant.parse("2026-11-29T10:15:30.123456Z");
  private static final String KEY = "ledger-wallet-local-test-only";

  /** HMAC-SHA-256(KEY, "ledger-wallet-api/hmac-key-check/v1"), computed independently in Python. */
  private static final String GOLDEN_CHECK =
      "49706e0d4a7aa7c5102e6cbd2e7064f254560fba2c08b74278390e2ecb2fa53d";

  /** ADR-0008 §5 step 2: a new, empty ledger stores the key check and starts. */
  @Test
  void storesTheKeyCheckOnANewLedger() {
    FakeMetadata metadata = new FakeMetadata(false);

    verifier(metadata, KEY).verify(NOW);

    assertThat(HexFormat.of().formatHex(metadata.rows.get(LedgerMetadataRepository.HMAC_KEY_CHECK)))
        .isEqualTo(GOLDEN_CHECK);
    assertThat(metadata.createdAt).isEqualTo(NOW);
  }

  /** ADR-0008 §5 step 4: the same key starts again without writing anything. */
  @Test
  void startsAgainWithTheSameKey() {
    FakeMetadata metadata = new FakeMetadata(false);
    verifier(metadata, KEY).verify(NOW);
    metadata.inserts = 0;
    metadata.hasEntries = true;

    verifier(metadata, KEY).verify(NOW.plusSeconds(60));

    assertThat(metadata.inserts).isZero();
  }

  /** FR-4.6: a different key refuses to start, and the error shows no key or hash. */
  @Test
  void refusesADifferentKeyWithoutRevealingIt() {
    FakeMetadata metadata = new FakeMetadata(false);
    verifier(metadata, KEY).verify(NOW);

    assertThatThrownBy(() -> verifier(metadata, "some-other-key").verify(NOW))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LEDGER_HMAC_KEY")
        .hasMessageNotContaining("some-other-key")
        .hasMessageNotContaining(KEY)
        .hasMessageNotContaining(GOLDEN_CHECK);
  }

  /** ADR-0008 §5 step 3: entries without a key check can't be verified, so refuse to start. */
  @Test
  void refusesALedgerWithEntriesButNoKeyCheck() {
    FakeMetadata metadata = new FakeMetadata(true);

    assertThatThrownBy(() -> verifier(metadata, KEY).verify(NOW))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("hmac_key_check");
    assertThat(metadata.rows).isEmpty();
    assertThat(metadata.inserts).isZero();
  }

  /** ADR-0008 §5: if another instance stored the same key first, this one agrees and starts. */
  @Test
  void agreesWithAConcurrentInstanceUsingTheSameKey() {
    FakeMetadata metadata = new FakeMetadata(false);
    metadata.racingValue = mac(KEY);

    verifier(metadata, KEY).verify(NOW);

    assertThat(metadata.inserts).isEqualTo(1);
  }

  /** ADR-0008 §5: if another instance stored a different key first, this one refuses. */
  @Test
  void refusesWhenAConcurrentInstanceStoredADifferentKey() {
    FakeMetadata metadata = new FakeMetadata(false);
    metadata.racingValue = mac("the-other-instances-key");

    assertThatThrownBy(() -> verifier(metadata, KEY).verify(NOW))
        .isInstanceOf(IllegalStateException.class);
  }

  /**
   * #105 (FR-4.6): another instance with the same key stores its check and posts the first entry
   * between this one's read and its entries check. This one reads again, agrees and starts.
   */
  @Test
  void startsWhenAnotherInstanceWithTheSameKeyPostsBetweenTheChecks() {
    FakeMetadata metadata = new FakeMetadata(false);
    metadata.beforeEntriesCheck = () -> metadata.otherInstanceStartsAndPosts(mac(KEY));

    verifier(metadata, KEY).verify(NOW);

    assertThat(metadata.inserts).isZero();
    assertThat(metadata.finds).isEqualTo(2);
  }

  /** #105 (FR-4.6): the same interleaving with a different key still refuses to start. */
  @Test
  void refusesWhenAnotherInstanceWithADifferentKeyPostsBetweenTheChecks() {
    FakeMetadata metadata = new FakeMetadata(false);
    metadata.beforeEntriesCheck =
        () -> metadata.otherInstanceStartsAndPosts(mac("the-other-instances-key"));

    assertThatThrownBy(() -> verifier(metadata, KEY).verify(NOW))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("LEDGER_HMAC_KEY is not the key");
    assertThat(metadata.inserts).isZero();
  }

  private static HmacKeyVerifier verifier(LedgerMetadataRepository metadata, String key) {
    return new HmacKeyVerifier(
        metadata, new HmacSha256EntryHasher(key.getBytes(StandardCharsets.UTF_8)));
  }

  private static byte[] mac(String key) {
    return new HmacSha256EntryHasher(key.getBytes(StandardCharsets.UTF_8))
        .mac(HmacKeyVerifier.KEY_CHECK_MESSAGE);
  }

  /**
   * In-memory {@code ledger_metadata} with the real semantics: insert-if-absent only, no updates.
   * {@code racingValue} simulates another instance inserting between this one's read and insert;
   * {@code beforeEntriesCheck} runs just before the entries check, to let another instance commit.
   */
  private static final class FakeMetadata implements LedgerMetadataRepository {
    final Map<String, byte[]> rows = new HashMap<>();
    boolean hasEntries;
    byte[] racingValue;
    Runnable beforeEntriesCheck;
    Instant createdAt;
    int inserts;
    int finds;

    FakeMetadata(boolean hasEntries) {
      this.hasEntries = hasEntries;
    }

    @Override
    public Optional<byte[]> find(String name) {
      finds++;
      return Optional.ofNullable(rows.get(name)).map(byte[]::clone);
    }

    @Override
    public void insertIfAbsent(String name, byte[] value, Instant at) {
      inserts++;
      if (racingValue != null) {
        rows.putIfAbsent(name, racingValue.clone());
      }
      if (rows.putIfAbsent(name, value.clone()) == null) {
        createdAt = at;
      }
    }

    @Override
    public boolean ledgerHasEntries() {
      if (beforeEntriesCheck != null) {
        beforeEntriesCheck.run();
      }
      return hasEntries;
    }

    /** Another instance stores its key check, starts, and commits the first entry. */
    void otherInstanceStartsAndPosts(byte[] itsKeyCheck) {
      rows.putIfAbsent(HMAC_KEY_CHECK, itsKeyCheck.clone());
      hasEntries = true;
    }
  }
}
