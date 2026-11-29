package com.ledgerwallet.repository;

import java.time.Instant;
import java.util.Optional;

/**
 * Access to {@code ledger_metadata}, the name/value table that holds the HMAC key check value
 * (NFR-DB-1, FR-4.6, ADR-0008 §5).
 *
 * <p>Rows are written once and never updated or deleted. The table has the same append-only
 * triggers as the ledger (ADR-0008 §1). It is used only by the startup key check.
 */
public interface LedgerMetadataRepository {

  /** Name of the row holding {@code HMAC-SHA-256(key, "ledger-wallet-api/hmac-key-check/v1")}. */
  String HMAC_KEY_CHECK = "hmac_key_check";

  /**
   * Returns the stored value for {@code name}, if the row exists.
   *
   * @param name e.g. {@link #HMAC_KEY_CHECK}
   */
  Optional<byte[]> find(String name);

  /**
   * Inserts the row unless one with this name already exists ({@code INSERT … ON CONFLICT (name) DO
   * NOTHING}). Callers read the row back afterwards, so two instances starting at once agree on one
   * value.
   *
   * @param createdAt from the injected clock, truncated to microseconds
   */
  void insertIfAbsent(String name, byte[] value, Instant createdAt);

  /**
   * Returns whether {@code ledger_entries} has any rows. The key check refuses to start when the
   * check value is missing but entries exist (ADR-0008 §5).
   */
  boolean ledgerHasEntries();
}
