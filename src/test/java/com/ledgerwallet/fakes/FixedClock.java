package com.ledgerwallet.fakes;

import com.ledgerwallet.repository.Clock;
import java.time.Duration;
import java.time.Instant;

/** A {@link Clock} that only moves when a test says so, e.g. for the FR-2.7 purge. */
public class FixedClock implements Clock {

  private Instant now;

  public FixedClock(Instant now) {
    this.now = now;
  }

  @Override
  public Instant now() {
    return now;
  }

  public void advance(Duration duration) {
    now = now.plus(duration);
  }
}
