package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Code review U4 #4: model calls run without the event lock, so only the lease protects a live
 * owner. The app refuses to start when the message budget is not shorter than the lease.
 */
class F05LeaseBudgetTest {

  @Test
  void theDefaultsAreSafe() {
    assertThatCode(() -> ConversationService.requireBudgetBelowLease(Duration.ofSeconds(12), Duration.ofSeconds(30)))
        .doesNotThrowAnyException();
  }

  @Test
  void aBudgetAsLongAsTheLeaseIsRefused() {
    assertThatThrownBy(() -> ConversationService.requireBudgetBelowLease(Duration.ofSeconds(30), Duration.ofSeconds(30)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("message-budget");
    assertThatThrownBy(() -> ConversationService.requireBudgetBelowLease(Duration.ofSeconds(40), Duration.ofSeconds(30)))
        .isInstanceOf(IllegalStateException.class);
  }
}
