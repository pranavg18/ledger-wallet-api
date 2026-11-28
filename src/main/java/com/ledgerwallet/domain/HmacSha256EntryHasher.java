package com.ledgerwallet.domain;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The FR-4.6 hash chain HMAC, with the exact message format of ADR-0008 §3.
 *
 * <p>The message is the tag {@code LWC1}, the previous hash, then every {@link EntryHashInput}
 * field in the order of the ADR-0008 table. Numbers are big-endian int64, UUIDs are 16 bytes in RFC
 * 9562 order, and strings are a 4-byte big-endian length followed by their UTF-8 bytes. Optional
 * values are {@code 0x00} for {@code null}, or {@code 0x01} followed by the value. This format must
 * never change once entries exist (FR-4.6).
 *
 * <p>Thread-safe: it holds only the immutable key and creates a new {@link Mac} for every call,
 * because a {@code Mac} is stateful (brain note {@code hmac-sha256-in-java-jca}).
 */
public final class HmacSha256EntryHasher implements EntryHasher {

  static final String ALGORITHM = "HmacSHA256";
  private static final byte[] FORMAT_TAG = "LWC1".getBytes(StandardCharsets.US_ASCII);

  private final SecretKeySpec key;

  /**
   * Creates a hasher for one key.
   *
   * @param keyBytes the UTF-8 bytes of {@code LEDGER_HMAC_KEY}, exactly as set (ADR-0008 §5);
   *     copied
   * @throws IllegalArgumentException if the key is empty
   */
  public HmacSha256EntryHasher(byte[] keyBytes) {
    Objects.requireNonNull(keyBytes, "keyBytes");
    if (keyBytes.length == 0) {
      throw new IllegalArgumentException("the HMAC key must not be empty (FR-4.6)");
    }
    this.key = new SecretKeySpec(keyBytes, ALGORITHM);
  }

  @Override
  public byte[] hash(EntryHashInput entry, byte[] previousHash) {
    return mac(message(entry, previousHash));
  }

  /**
   * Returns {@code HMAC-SHA-256(key, message)} for an arbitrary message, e.g. the fixed key-check
   * string of ADR-0008 §5.
   */
  public byte[] mac(byte[] message) {
    Objects.requireNonNull(message, "message");
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(key);
      return mac.doFinal(message);
    } catch (GeneralSecurityException e) {
      // Every Java platform must support HmacSHA256, so this means a broken JDK.
      throw new IllegalStateException("HmacSHA256 is not available", e);
    }
  }

  /**
   * Builds the ADR-0008 §3 message. Package-private so tests can pin the exact bytes.
   *
   * @throws IllegalArgumentException if {@code previousHash} is not {@value #HASH_LENGTH} bytes
   */
  static byte[] message(EntryHashInput entry, byte[] previousHash) {
    Objects.requireNonNull(entry, "entry");
    Objects.requireNonNull(previousHash, "previousHash");
    if (previousHash.length != HASH_LENGTH) {
      throw new IllegalArgumentException("previousHash must be " + HASH_LENGTH + " bytes");
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream(160);
    out.writeBytes(FORMAT_TAG);
    out.writeBytes(previousHash);
    writeUuid(out, entry.entryId());
    writeUuid(out, entry.walletId());
    writeLong(out, entry.seq());
    writeString(out, entry.currency());
    writeLong(out, entry.amountMinor());
    writeUuid(out, entry.transactionId());
    writeString(out, entry.transactionType());
    writeLong(out, epochMicros(entry.transactionCreatedAt()));
    writeString(out, entry.idempotencyKey());
    if (entry.description() == null) {
      out.write(0x00);
    } else {
      out.write(0x01);
      writeString(out, entry.description());
    }
    if (entry.reversesTransactionId() == null) {
      out.write(0x00);
    } else {
      out.write(0x01);
      writeUuid(out, entry.reversesTransactionId());
    }
    return out.toByteArray();
  }

  /** Microseconds since the epoch. {@link EntryHashInput} already rejects finer precision. */
  private static long epochMicros(Instant instant) {
    return Math.addExact(
        Math.multiplyExact(instant.getEpochSecond(), 1_000_000L), instant.getNano() / 1_000L);
  }

  private static void writeLong(ByteArrayOutputStream out, long value) {
    out.writeBytes(ByteBuffer.allocate(Long.BYTES).putLong(value).array());
  }

  private static void writeUuid(ByteArrayOutputStream out, UUID value) {
    out.writeBytes(
        ByteBuffer.allocate(16)
            .putLong(value.getMostSignificantBits())
            .putLong(value.getLeastSignificantBits())
            .array());
  }

  private static void writeString(ByteArrayOutputStream out, String value) {
    byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
    out.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(utf8.length).array());
    out.writeBytes(utf8);
  }
}
