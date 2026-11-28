package com.ledgerwallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * The hash chain HMAC follows ADR-0008 §3 byte for byte (FR-4.6, TQ-1).
 *
 * <p>The golden values were computed independently with Python's {@code hmac} module, from the
 * ADR-0008 table, not from this code. If one of these tests fails, the chain format has changed,
 * and every stored chain would stop verifying. Never "fix" these constants. Fix the code.
 */
class HmacSha256EntryHasherTest {

  private static final HexFormat HEX = HexFormat.of();
  private static final byte[] KEY =
      "ledger-wallet-golden-test-key".getBytes(StandardCharsets.UTF_8);
  private static final HmacSha256EntryHasher HASHER = new HmacSha256EntryHasher(KEY);

  /** A seq-1 transfer debit, with no description. */
  private static final EntryHashInput FIRST =
      new EntryHashInput(
          UUID.fromString("0193b2a4-7c1e-7a10-8000-000000000001"),
          UUID.fromString("3f0c2a9e-1b4d-4c8e-9a7f-5d6e7f809a1b"),
          1,
          "INR",
          -1_000,
          UUID.fromString("0193b2a4-7c1e-7a10-8000-0000000000aa"),
          "TRANSFER",
          Instant.parse("2026-11-29T10:15:30.123456Z"),
          "key-1",
          null,
          null);

  /** The next entry of the same wallet: a reversal with a non-ASCII reason. */
  private static final EntryHashInput SECOND =
      new EntryHashInput(
          UUID.fromString("0193b2a4-7c1e-7a10-8000-000000000002"),
          UUID.fromString("3f0c2a9e-1b4d-4c8e-9a7f-5d6e7f809a1b"),
          2,
          "INR",
          1_000,
          UUID.fromString("0193b2a4-7c1e-7a10-8000-0000000000bb"),
          "REVERSAL",
          Instant.parse("2026-11-29T10:16:00.000001Z"),
          "key-2",
          "Refund – café ₹",
          UUID.fromString("0193b2a4-7c1e-7a10-8000-0000000000aa"));

  private static final String FIRST_MESSAGE =
      "4c574331"
          + "0000000000000000000000000000000000000000000000000000000000000000"
          + "0193b2a47c1e7a108000000000000001"
          + "3f0c2a9e1b4d4c8e9a7f5d6e7f809a1b"
          + "0000000000000001"
          + "00000003494e52"
          + "fffffffffffffc18"
          + "0193b2a47c1e7a1080000000000000aa"
          + "000000085452414e53464552"
          + "0006616792a5b6c0"
          + "000000056b65792d31"
          + "00"
          + "00";
  private static final String FIRST_HMAC =
      "e296fd48ba1d5056d9efbd610ec274a9bf4d9ed0eeb8e777a40a1718aab257da";
  private static final String SECOND_HMAC =
      "896eadf29239dcc010dc3cc61b0adc1156829fe87d0bb207e2361f7dc1a70db6";
  private static final String FIRST_WITH_EMPTY_DESCRIPTION_HMAC =
      "87507bdddddd0ddffb49c27ac5be64302321fb6c81f31a6daef03b4f4a3384c0";

  /** FR-4.6, ADR-0008 §3: the message bytes are exactly the ADR-0008 layout. */
  @Test
  void buildsTheExactAdr0008Message() {
    byte[] message = HmacSha256EntryHasher.message(FIRST, EntryHasher.genesis());

    assertThat(message).hasSize(138);
    assertThat(HEX.formatHex(message)).isEqualTo(FIRST_MESSAGE);
  }

  /** FR-4.6: the first entry's HMAC matches the independently computed value. */
  @Test
  void hashesTheFirstEntryFromGenesis() {
    assertThat(HEX.formatHex(HASHER.hash(FIRST, EntryHasher.genesis()))).isEqualTo(FIRST_HMAC);
  }

  /** FR-4.6: the next entry chains to the previous HMAC, and UTF-8 strings are length-prefixed. */
  @Test
  void chainsTheSecondEntryToTheFirst() {
    byte[] first = HASHER.hash(FIRST, EntryHasher.genesis());

    assertThat(HEX.formatHex(HASHER.hash(SECOND, first))).isEqualTo(SECOND_HMAC);
  }

  /** ADR-0008 §3: an empty description and a missing one are different messages. */
  @Test
  void distinguishesAnEmptyDescriptionFromNull() {
    EntryHashInput emptyDescription = withDescription(FIRST, "");

    byte[] hash = HASHER.hash(emptyDescription, EntryHasher.genesis());

    assertThat(HEX.formatHex(hash))
        .isEqualTo(FIRST_WITH_EMPTY_DESCRIPTION_HMAC)
        .isNotEqualTo(FIRST_HMAC);
  }

  /** FR-4.6, FR-5.5: changing any covered value, or the previous hash, changes the HMAC. */
  @Test
  void changesWhenAnyCoveredValueChanges() {
    byte[] original = HASHER.hash(FIRST, EntryHasher.genesis());
    byte[] otherPrevious = EntryHasher.genesis();
    otherPrevious[31] = 1;

    assertThat(HASHER.hash(withDescription(FIRST, "edited"), EntryHasher.genesis()))
        .isNotEqualTo(original);
    assertThat(HASHER.hash(FIRST, otherPrevious)).isNotEqualTo(original);
    assertThat(
            new HmacSha256EntryHasher("another-key".getBytes(StandardCharsets.UTF_8))
                .hash(FIRST, EntryHasher.genesis()))
        .isNotEqualTo(original);
  }

  /** FR-3.5: hashing from many threads at once gives the same bytes as one thread. */
  @Test
  void isSafeToCallFromManyThreads() throws Exception {
    byte[] expected = HASHER.hash(SECOND, HASHER.hash(FIRST, EntryHasher.genesis()));
    ExecutorService pool = Executors.newFixedThreadPool(8);
    try {
      List<Callable<Boolean>> tasks = new ArrayList<>();
      for (int t = 0; t < 8; t++) {
        tasks.add(() -> {
          for (int i = 0; i < 2_000; i++) {
            byte[] first = HASHER.hash(FIRST, EntryHasher.genesis());
            if (!java.util.Arrays.equals(HASHER.hash(SECOND, first), expected)) {
              return false;
            }
          }
          return true;
        });
      }
      for (Future<Boolean> result : pool.invokeAll(tasks, 60, TimeUnit.SECONDS)) {
        assertThat(result.get()).isTrue();
      }
    } finally {
      pool.shutdownNow();
    }
  }

  /** ADR-0008 §3: the previous hash must be exactly 32 bytes; the hasher checks nothing else. */
  @Test
  void rejectsAPreviousHashOfTheWrongLength() {
    assertThatThrownBy(() -> HASHER.hash(FIRST, new byte[31]))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(HASHER.hash(SECOND, EntryHasher.genesis())).hasSize(EntryHasher.HASH_LENGTH);
  }

  /** FR-4.6: an empty key is never accepted. */
  @Test
  void rejectsAnEmptyKey() {
    assertThatThrownBy(() -> new HmacSha256EntryHasher(new byte[0]))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static EntryHashInput withDescription(EntryHashInput e, String description) {
    return new EntryHashInput(
        e.entryId(),
        e.walletId(),
        e.seq(),
        e.currency(),
        e.amountMinor(),
        e.transactionId(),
        e.transactionType(),
        e.transactionCreatedAt(),
        e.idempotencyKey(),
        description,
        e.reversesTransactionId());
  }
}
