package com.orderdesk.eval;

import com.orderdesk.support.Containers;
import com.orderdesk.support.ModelStubs;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Shared settings of the evaluation runs: the scripted model, the real payment mock, the outbox on. */
final class EvalSettings {

  private EvalSettings() {}

  static void register(DynamicPropertyRegistry registry) {
    ModelStubs.primaryOnly(registry);
    registry.add("orderdesk.llm.call-timeout", () -> "3s");
    registry.add("orderdesk.llm.message-budget", () -> "6s");
    registry.add("orderdesk.payments.base-url", Containers::paymentsUrl);
    registry.add("orderdesk.outbox.enabled", () -> "true");
    registry.add("orderdesk.outbox.poll-interval", () -> "200ms");
  }
}
