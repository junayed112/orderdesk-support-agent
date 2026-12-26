package com.orderdesk.llm;

import java.time.Duration;

/**
 * The time all model calls of one message may take together (12 s by default). Measured in real
 * elapsed time, not the injected clock, because it limits how long a request waits on a provider.
 */
public final class LlmBudget {

  private final long startNanos;
  private final long totalNanos;

  private LlmBudget(Duration total) {
    this.startNanos = System.nanoTime();
    this.totalNanos = total.toNanos();
  }

  public static LlmBudget of(Duration total) {
    return new LlmBudget(total);
  }

  /** Time left; never negative. */
  public Duration remaining() {
    long left = totalNanos - (System.nanoTime() - startNanos);
    return Duration.ofNanos(Math.max(0, left));
  }
}
