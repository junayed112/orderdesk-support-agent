package com.orderdesk.core.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** F19: the webhook's total time budget (15 s by default) and the model budget it leaves. */
class F19TimeBudgetTest {

  private final AtomicLong nanos = new AtomicLong(1_000_000_000L);

  private TimeBudget budget(Duration total) {
    return TimeBudget.start(total, nanos::get);
  }

  private void elapse(Duration d) {
    nanos.addAndGet(d.toNanos());
  }

  @Test
  void aFreshBudgetHasItsWholeTimeLeft() {
    TimeBudget b = budget(Duration.ofSeconds(15));

    assertThat(b.total()).isEqualTo(Duration.ofSeconds(15));
    assertThat(b.remaining()).isEqualTo(Duration.ofSeconds(15));
    assertThat(b.expired()).isFalse();
  }

  @Test
  void theRemainingTimeShrinksAndNeverGoesNegative() {
    TimeBudget b = budget(Duration.ofSeconds(15));

    elapse(Duration.ofSeconds(10));
    assertThat(b.remaining()).isEqualTo(Duration.ofSeconds(5));
    assertThat(b.expired()).isFalse();

    elapse(Duration.ofSeconds(6));
    assertThat(b.remaining()).isEqualTo(Duration.ZERO);
    assertThat(b.expired()).isTrue();
  }

  @Test
  void theModelBudgetIsCappedByTheMaximumAndByTheReserve() {
    TimeBudget b = budget(Duration.ofSeconds(15));
    Duration max = Duration.ofSeconds(12);
    Duration reserve = Duration.ofSeconds(2);

    assertThat(b.llmBudget(max, reserve)).as("15 s left: the 12 s maximum").isEqualTo(Duration.ofSeconds(12));

    elapse(Duration.ofSeconds(5));
    assertThat(b.llmBudget(max, reserve)).as("10 s left minus the 2 s reserve").isEqualTo(Duration.ofSeconds(8));

    elapse(Duration.ofSeconds(9));
    assertThat(b.llmBudget(max, reserve)).as("1 s left is inside the reserve").isEqualTo(Duration.ZERO);
  }
}
