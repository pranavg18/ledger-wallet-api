package com.ledgerwallet.api;

import static com.ledgerwallet.api.ProblemType.INTERNAL_ERROR;
import static com.ledgerwallet.api.ProblemType.NOT_ACCEPTABLE;
import static com.ledgerwallet.api.ProblemType.TRANSACTION_NOT_FOUND;
import static com.ledgerwallet.api.ProblemType.VALIDATION_FAILED;

import com.ledgerwallet.service.TransactionService;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/v1/transactions/{transactionId}} (FR-4.7). */
@RestController
@RequestMapping(path = "/api/v1/transactions", produces = MediaType.APPLICATION_JSON_VALUE)
public class TransactionController {

  private final TransactionService transactions;

  public TransactionController(TransactionService transactions) {
    this.transactions = transactions;
  }

  /** Returns the transaction and all its entries: 200, or 404 {@code TRANSACTION_NOT_FOUND}. */
  @GetMapping("/{transactionId}")
  @ProblemResponses({VALIDATION_FAILED, TRANSACTION_NOT_FOUND, NOT_ACCEPTABLE, INTERNAL_ERROR})
  public TransactionResponse get(@PathVariable UUID transactionId) {
    return TransactionResponse.of(transactions.getTransaction(transactionId));
  }
}
