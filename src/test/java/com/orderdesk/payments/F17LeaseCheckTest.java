package com.orderdesk.payments;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Code review U7 #3: the outbox lease must outlast three provider calls (reconcile, send, last reconcile). */
class F17LeaseCheckTest {

  @Test
  void aLeaseShorterThanThreeCallsStopsStartUp() {
    assertThatThrownBy(() -> RefundOutboxWorker.requireLeaseCoversCalls(Duration.ofSeconds(45), Duration.ofSeconds(22)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("orderdesk.outbox.lease");
  }

  @Test
  void theDefaultLeaseCoversThreeDefaultCalls() {
    assertThatCode(() -> RefundOutboxWorker.requireLeaseCoversCalls(Duration.ofSeconds(90), Duration.ofSeconds(22)))
        .doesNotThrowAnyException();
  }
}
