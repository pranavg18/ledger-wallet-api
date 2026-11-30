package com.ledgerwallet.fakes;

import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.repository.LedgerRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** In-memory, append-only {@link LedgerRepository} for service unit tests (SE-6). */
public class InMemoryLedgerRepository implements LedgerRepository {

  private final Map<UUID, LedgerTransaction> transactions = new LinkedHashMap<>();

  @Override
  public void insert(LedgerTransaction transaction) {
    transactions.put(transaction.id(), transaction);
  }

  @Override
  public Optional<ChainHead> findChainHead(UUID walletId) {
    return entriesOf(walletId).stream()
        .max(Comparator.comparingLong(Entry::seq))
        .map(e -> new ChainHead(e.seq(), e.hmac()));
  }

  @Override
  public Optional<UUID> findReversalOf(UUID transactionId) {
    return transactions.values().stream()
        .filter(t -> transactionId.equals(t.reversesTransactionId()))
        .map(LedgerTransaction::id)
        .findFirst();
  }

  @Override
  public Optional<LedgerTransaction> findTransaction(UUID id) {
    return Optional.ofNullable(transactions.get(id));
  }

  @Override
  public List<StatementEntry> findStatementPage(UUID walletId, long beforeSeq, int limit) {
    return entriesOf(walletId).stream()
        .filter(e -> e.seq() < beforeSeq)
        .sorted(Comparator.comparingLong(Entry::seq).reversed())
        .limit(limit)
        .map(e -> new StatementEntry(e, transactions.get(e.transactionId()).createdAt()))
        .toList();
  }

  private List<Entry> entriesOf(UUID walletId) {
    List<Entry> entries = new ArrayList<>();
    transactions
        .values()
        .forEach(t ->
            t.entries().stream()
                .filter(e -> Objects.equals(e.walletId(), walletId))
                .forEach(entries::add));
    return entries;
  }
}
