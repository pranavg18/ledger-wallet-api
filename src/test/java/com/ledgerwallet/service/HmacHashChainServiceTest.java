package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerwallet.domain.Discrepancy;
import com.ledgerwallet.domain.DiscrepancyType;
import com.ledgerwallet.domain.EntryHashInput;
import com.ledgerwallet.domain.EntryHasher;
import com.ledgerwallet.domain.HmacSha256EntryHasher;
import com.ledgerwallet.repository.ReconciliationQueries;
import com.ledgerwallet.repository.ReconciliationQueries.StoredChainEntry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * The chain walk reports exactly what ADR-0008 §4's tampering table says (FR-5.5, FR-4.6).
 *
 * <p>Each test builds a genuine chain with the real hasher, then tampers with it the way an owner
 * or superuser could with the triggers disabled.
 */
class HmacHashChainServiceTest {

  private static final HmacSha256EntryHasher HASHER =
      new HmacSha256EntryHasher("chain-walk-test-key".getBytes(StandardCharsets.UTF_8));
  private static final UUID WALLET = UUID.fromString("3f0c2a9e-1b4d-4c8e-9a7f-5d6e7f809a1b");
  private static final Instant START = Instant.parse("2026-11-29T10:00:00Z");

  /** FR-5.5: an untouched chain has no discrepancies. */
  @Test
  void reportsNothingForAnIntactChain() {
    assertThat(verify(chain(5))).isEmpty();
  }

  /** FR-5.5: a wallet with no entries has nothing to report. */
  @Test
  void reportsNothingForAWalletWithoutEntries() {
    assertThat(verify(List.of())).isEmpty();
  }

  /** ADR-0008 §4: changed entry content is reported once, on that entry only. */
  @Test
  void reportsAChangedEntryOnceAtThatEntry() {
    List<StoredChainEntry> chain = chain(5);
    StoredChainEntry original = chain.get(2);
    chain.set(
        2, new StoredChainEntry(withAmount(original.input(), 999_999), original.storedHmac()));

    List<Discrepancy> found = verify(chain);

    assertThat(found).hasSize(1);
    Discrepancy d = found.get(0);
    assertThat(d.type()).isEqualTo(DiscrepancyType.HASH_CHAIN_BROKEN);
    assertThat(d.id()).isEqualTo(original.input().entryId().toString());
    assertThat(d.actual()).isEqualTo(HexFormat.of().formatHex(original.storedHmac()));
    assertThat(d.expected()).isNotEqualTo(d.actual()).hasSize(64);
  }

  /** ADR-0008 §4: changed transaction content breaks the entry it is hashed into. */
  @Test
  void reportsAChangedTransactionDescription() {
    List<StoredChainEntry> chain = chain(4);
    StoredChainEntry original = chain.get(1);
    chain.set(
        1,
        new StoredChainEntry(withDescription(original.input(), "edited"), original.storedHmac()));

    assertThat(ids(verify(chain))).containsExactly(original.input().entryId());
  }

  /** ADR-0008 §4: a deleted interior entry is reported on the next surviving entry. */
  @Test
  void reportsAnInteriorDeletionOnTheNextEntry() {
    List<StoredChainEntry> chain = chain(5);
    UUID next = chain.get(3).input().entryId();
    chain.remove(2);

    assertThat(ids(verify(chain))).containsExactly(next);
  }

  /** ADR-0008 §4: if the first entries are gone, the first survivor is reported (seq above 1). */
  @Test
  void reportsTheFirstSurvivorWhenTheChainStartIsDeleted() {
    List<StoredChainEntry> chain = chain(4);
    UUID survivor = chain.get(2).input().entryId();
    chain.remove(0);
    chain.remove(0);

    assertThat(ids(verify(chain))).containsExactly(survivor);
  }

  /** ADR-0008 §4: an inserted entry has no valid HMAC without the key. */
  @Test
  void reportsAnInsertedEntry() {
    List<StoredChainEntry> chain = chain(3);
    EntryHashInput forged = input(4, 50_000, "forged-key");
    chain.add(new StoredChainEntry(forged, filled(0x5a)));

    assertThat(ids(verify(chain))).containsExactly(forged.entryId());
  }

  /** ADR-0008 §4: a replaced HMAC breaks that entry and the next, then the walk recovers. */
  @Test
  void reportsAReplacedHmacOnThatEntryAndTheNext() {
    List<StoredChainEntry> chain = chain(5);
    StoredChainEntry victim = chain.get(1);
    chain.set(1, new StoredChainEntry(victim.input(), filled(0x11)));

    assertThat(ids(verify(chain)))
        .containsExactly(victim.input().entryId(), chain.get(2).input().entryId());
  }

  /** FR-4.6: deleting the newest entries is the accepted gap, invisible to the walk. */
  @Test
  void cannotSeeTailDeletion() {
    List<StoredChainEntry> chain = chain(5);
    chain.remove(4);
    chain.remove(3);

    assertThat(verify(chain)).isEmpty();
  }

  /** ADR-0008 §4: a gap plus a MAC mismatch on one entry is still a single discrepancy. */
  @Test
  void reportsEachEntryAtMostOnce() {
    List<StoredChainEntry> chain = chain(4);
    StoredChainEntry afterGap = chain.get(2);
    chain.remove(1);
    chain.set(1, new StoredChainEntry(withAmount(afterGap.input(), 7), afterGap.storedHmac()));

    assertThat(verify(chain)).hasSize(1);
  }

  /** Defensive: a stored HMAC of the wrong length is reported as broken, and the walk goes on. */
  @Test
  void survivesAStoredHmacOfTheWrongLength() {
    List<StoredChainEntry> chain = chain(3);
    StoredChainEntry victim = chain.get(0);
    chain.set(0, new StoredChainEntry(victim.input(), new byte[7]));

    List<Discrepancy> found = verify(chain);

    assertThat(ids(found))
        .containsExactly(victim.input().entryId(), chain.get(1).input().entryId());
    assertThat(found.get(0).actual()).isEqualTo("0".repeat(64));
  }

  /** NFR-PERF-2: the one-pass walk finds exactly what the per-wallet walk finds. */
  @Test
  void verifyAllMatchesThePerWalletWalk() {
    UUID other = UUID.fromString("7c1e2a9e-1b4d-4c8e-9a7f-5d6e7f809a1b");
    List<StoredChainEntry> ledger = new ArrayList<>(chainFor(WALLET, 4));
    List<StoredChainEntry> tampered = chainFor(other, 4);
    StoredChainEntry victim = tampered.get(1);
    tampered.set(1, new StoredChainEntry(withAmount(victim.input(), 1), victim.storedHmac()));
    ledger.addAll(tampered);
    HmacHashChainService service = new HmacHashChainService(new FakeQueries(ledger), HASHER);

    List<Discrepancy> all = service.verifyAll();

    assertThat(ids(all)).containsExactly(victim.input().entryId());
    assertThat(all)
        .containsExactlyInAnyOrderElementsOf(
            java.util.stream.Stream.concat(
                    service.verify(WALLET).stream(), service.verify(other).stream())
                .toList());
  }

  /** ADR-0008 §4: each wallet's chain starts again from genesis and seq 1. */
  @Test
  void verifyAllRestartsAtEachWallet() {
    List<StoredChainEntry> ledger = new ArrayList<>(chainFor(WALLET, 3));
    ledger.addAll(chainFor(UUID.fromString("7c1e2a9e-1b4d-4c8e-9a7f-5d6e7f809a1b"), 4));

    assertThat(new HmacHashChainService(new FakeQueries(ledger), HASHER).verifyAll()).isEmpty();
  }

  // --- helpers -----------------------------------------------------------------------------

  private static List<Discrepancy> verify(List<StoredChainEntry> chain) {
    return new HmacHashChainService(new FakeQueries(chain), HASHER).verify(WALLET);
  }

  /** Builds a genuine chain of {@code length} entries for one wallet, seq 1 to length. */
  private static List<StoredChainEntry> chain(int length) {
    return chainFor(WALLET, length);
  }

  /** Builds a genuine chain of {@code length} entries for {@code wallet}. */
  private static List<StoredChainEntry> chainFor(UUID wallet, int length) {
    List<StoredChainEntry> chain = new ArrayList<>();
    byte[] previous = EntryHasher.genesis();
    for (int seq = 1; seq <= length; seq++) {
      EntryHashInput input =
          inputFor(wallet, seq, seq % 2 == 0 ? -100L * seq : 100L * seq, "key-" + seq);
      byte[] hmac = HASHER.hash(input, previous);
      chain.add(new StoredChainEntry(input, hmac));
      previous = hmac;
    }
    return chain;
  }

  private static EntryHashInput input(long seq, long amount, String idempotencyKey) {
    return inputFor(WALLET, seq, amount, idempotencyKey);
  }

  private static EntryHashInput inputFor(
      UUID wallet, long seq, long amount, String idempotencyKey) {
    return new EntryHashInput(
        UUID.randomUUID(),
        wallet,
        seq,
        "INR",
        amount,
        UUID.randomUUID(),
        "TRANSFER",
        START.plusSeconds(seq),
        idempotencyKey,
        null,
        null);
  }

  private static EntryHashInput withAmount(EntryHashInput e, long amount) {
    return new EntryHashInput(
        e.entryId(),
        e.walletId(),
        e.seq(),
        e.currency(),
        amount,
        e.transactionId(),
        e.transactionType(),
        e.transactionCreatedAt(),
        e.idempotencyKey(),
        e.description(),
        e.reversesTransactionId());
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

  private static byte[] filled(int value) {
    byte[] bytes = new byte[EntryHasher.HASH_LENGTH];
    java.util.Arrays.fill(bytes, (byte) value);
    return bytes;
  }

  private static List<UUID> ids(List<Discrepancy> found) {
    return found.stream().map(d -> UUID.fromString(d.id())).toList();
  }

  /** Serves one wallet's chain. The other queries aren't used by the walk. */
  private record FakeQueries(List<StoredChainEntry> chain) implements ReconciliationQueries {

    @Override
    public List<StoredChainEntry> chainEntries(UUID walletId) {
      return chain.stream().filter(e -> e.input().walletId().equals(walletId)).toList();
    }

    /**
     * Every wallet's entries together, as the real query's {@code (wallet_id, seq)} order gives.
     */
    @Override
    public void forEachChainEntry(Consumer<StoredChainEntry> action) {
      chain.stream()
          .sorted(
              Comparator.comparing((StoredChainEntry e) -> e.input().walletId().toString())
                  .thenComparingLong(e -> e.input().seq()))
          .forEach(action);
    }

    @Override
    public List<CurrencyTotal> currencyTotals() {
      throw new UnsupportedOperationException();
    }

    @Override
    public List<Discrepancy> unbalancedTransactions() {
      throw new UnsupportedOperationException();
    }

    @Override
    public List<Discrepancy> balanceMismatches() {
      throw new UnsupportedOperationException();
    }

    @Override
    public LedgerCounts counts() {
      throw new UnsupportedOperationException();
    }

    @Override
    public List<UUID> walletIds() {
      throw new UnsupportedOperationException();
    }
  }
}
