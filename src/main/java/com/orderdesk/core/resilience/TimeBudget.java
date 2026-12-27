package com.orderdesk.core.resilience;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * F19: the total time one webhook call may take (15 s by default), started when the message is
 * taken. Real elapsed time, not the injected clock: it limits how long a customer waits.
 */
public final class TimeBudget {

  private final long startNanos;
  private final Duration total;
  private final LongSupplier nanoTime;

  private TimeBudget(Duration total, LongSupplier nanoTime) {
    this.total = total;
    this.nanoTime = nanoTime;
    this.startNanos = nanoTime.getAsLong();
  }

  public static TimeBudget start(Duration total) {
    return new TimeBudget(total, System::nanoTime);
  }

  public static TimeBudget start(Duration total, LongSupplier nanoTime) {
    return new TimeBudget(total, nanoTime);
  }

  public Duration total() {
    return total;
  }

  /** Time left; never negative. */
  public Duration remaining() {
    long left = total.toNanos() - (nanoTime.getAsLong() - startNanos);
    return Duration.ofNanos(Math.max(0, left));
  }

  public boolean expired() {
    return remaining().isZero();
  }

  /** What the model calls may still use: at most {@code max}, and never the {@code reserve}. */
  public Duration llmBudget(Duration max, Duration reserve) {
    Duration left = remaining().minus(reserve);
    if (left.isNegative()) {
      return Duration.ZERO;
    }
    return left.compareTo(max) < 0 ? left : max;
  }
}
