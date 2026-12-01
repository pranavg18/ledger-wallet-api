package com.ledgerwallet.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgerwallet.repository.LedgerRepository.ChainHead;
import org.junit.jupiter.api.Test;

/** ADR-0005 §3, ADR-0008 §3: the chain head the next entry continues from. */
class ChainHeadTest {

  /** FR-4.6: the head is a real entry, with a 32-byte HMAC, like {@code Entry}. */
  @Test
  void rejectsAShortHmacOrSeqBelowOne() {
    assertThatThrownBy(() -> new ChainHead(1, new byte[31]))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ChainHead(0, new byte[32]))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** The stored HMAC can't be changed through the record, and compares by content. */
  @Test
  void copiesItsHmac() {
    byte[] hmac = new byte[32];
    ChainHead head = new ChainHead(7, hmac);

    hmac[0] = 1;
    head.hmac()[1] = 1;

    assertThat(head).isEqualTo(new ChainHead(7, new byte[32]));
  }
}
