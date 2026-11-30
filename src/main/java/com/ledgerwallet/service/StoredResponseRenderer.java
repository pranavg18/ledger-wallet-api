package com.ledgerwallet.service;

import com.ledgerwallet.domain.DomainException;

/**
 * Renders a stored domain failure into the exact response shape used by the API (FR-2.3, FR-2.6).
 *
 * <p>The API implementation owns the problem-details mapping and serialization. The service depends
 * only on this boundary and stores the returned status, content type and body unchanged. Once the
 * posting transaction contract is merged, this renderer will also render successful ledger
 * transactions for the API response.
 */
public interface StoredResponseRenderer {

  /**
   * Renders a domain failure using the same writer and problem mapping as the live API response.
   */
  IdempotencyService.Response render(DomainException exception);

  /** Renders a successful transaction with its system-account flags before it is stored. */
  IdempotencyService.Response renderTransaction(TransactionService.TransactionView transaction);
}
