package com.ledgerwallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerwallet.domain.Entry;
import com.ledgerwallet.domain.LedgerTransaction;
import com.ledgerwallet.domain.Money;
import com.ledgerwallet.domain.PostingCommand;
import com.ledgerwallet.domain.TransactionType;
import com.ledgerwallet.service.TransactionService.TransactionView;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransferServiceTest {

  @Test
  void postsATransferAndMarksBothWalletsAsUserWallets() {
    LedgerPostingService engine = mock(LedgerPostingService.class);
    TransferService transfers = new TransferService(engine);
    UUID source = UUID.randomUUID();
    UUID destination = UUID.randomUUID();
    UUID transactionId = UUID.randomUUID();
    Currency inr = Currency.getInstance("INR");
    LedgerTransaction transaction =
        new LedgerTransaction(
            transactionId,
            TransactionType.TRANSFER,
            "rent",
            "transfer-key",
            null,
            Instant.parse("2026-11-29T00:00:00Z"),
            List.of(
                new Entry(
                    UUID.randomUUID(),
                    transactionId,
                    source,
                    new Money(-500, inr),
                    1,
                    new byte[32]),
                new Entry(
                    UUID.randomUUID(),
                    transactionId,
                    destination,
                    new Money(500, inr),
                    1,
                    new byte[32])));
    PostingCommand expected =
        PostingCommand.transfer(
            source,
            destination,
            new Money(500, Currency.getInstance("INR")),
            "rent",
            "transfer-key");
    when(engine.post(expected)).thenReturn(transaction);

    TransactionView result =
        transfers.transfer(source, destination, 500, "INR", "rent", "transfer-key");

    verify(engine).post(expected);
    assertThat(result.transaction()).isSameAs(transaction);
    assertThat(result.systemAccountIds()).isEmpty();
  }
}
