package com.ledgerwallet.fakes;

import com.ledgerwallet.domain.DomainException;
import com.ledgerwallet.domain.ErrorCode;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.Wallet;
import com.ledgerwallet.repository.WalletRepository;
import java.time.Instant;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** In-memory {@link WalletRepository} for service unit tests (SE-6), with the uniqueness rule. */
public class InMemoryWalletRepository implements WalletRepository {

  private final Map<UUID, Wallet> wallets = new LinkedHashMap<>();

  @Override
  public void insert(Wallet wallet) {
    if (exists(wallet.userId(), wallet.currency())) {
      throw new DomainException(
          ErrorCode.WALLET_ALREADY_EXISTS, "The user already has a wallet in this currency.");
    }
    wallets.put(wallet.id(), wallet);
  }

  @Override
  public boolean insertSystemAccountIfAbsent(UUID id, Currency currency, Instant createdAt) {
    if (exists(null, currency)) {
      return false;
    }
    wallets.put(id, new Wallet(id, null, Money.zero(currency), createdAt));
    return true;
  }

  @Override
  public Optional<Wallet> findById(UUID id) {
    return Optional.ofNullable(wallets.get(id));
  }

  @Override
  public Optional<Wallet> findSystemAccount(Currency currency) {
    return wallets.values().stream()
        .filter(w -> w.isSystemAccount() && w.currency().equals(currency))
        .findFirst();
  }

  @Override
  public List<Wallet> lockForPosting(Set<UUID> walletIds) {
    return walletIds.stream().map(wallets::get).filter(Objects::nonNull).toList();
  }

  @Override
  public void updateBalance(UUID walletId, long balanceMinor) {
    Wallet w = wallets.get(walletId);
    wallets.put(
        walletId,
        new Wallet(w.id(), w.userId(), new Money(balanceMinor, w.currency()), w.createdAt()));
  }

  private boolean exists(UUID userId, Currency currency) {
    return wallets.values().stream()
        .anyMatch(w -> Objects.equals(w.userId(), userId) && w.currency().equals(currency));
  }
}
