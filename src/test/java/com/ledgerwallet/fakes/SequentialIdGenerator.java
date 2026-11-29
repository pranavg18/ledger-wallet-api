package com.ledgerwallet.fakes;

import com.ledgerwallet.repository.IdGenerator;
import java.util.UUID;

/** An {@link IdGenerator} giving predictable IDs, so tests can name them. */
public class SequentialIdGenerator implements IdGenerator {

  private long next = 1;

  @Override
  public UUID newV4() {
    return new UUID(0x4000L, next++);
  }

  @Override
  public UUID newV7() {
    return new UUID(0x7000L, next++);
  }
}
