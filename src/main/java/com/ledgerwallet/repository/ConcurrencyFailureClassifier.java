package com.ledgerwallet.repository;

/** Determines which storage failures allow the operation to be retried (FR-3.4). */
public interface ConcurrencyFailureClassifier {

  boolean isRetryable(Throwable failure);
}
