package com.orderdesk.eval;

import com.orderdesk.support.ModelStubs;
import java.util.function.Supplier;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Shared settings of the evaluation runs: the scripted model, the real payment mock, the outbox on.
 * Each eval class passes its own payment mock: the mock keeps refunds in memory, and a refund that
 * one class's outbox pays after its case ends must not show up in another class's run.
 */
final class EvalSettings {

  private EvalSettings() {}

  static void register(DynamicPropertyRegistry registry, Supplier<Object> paymentsUrl) {
    ModelStubs.primaryOnly(registry);
    registry.add("orderdesk.llm.call-timeout", () -> "3s");
    registry.add("orderdesk.llm.message-budget", () -> "6s");
    registry.add("orderdesk.payments.base-url", paymentsUrl);
    registry.add("orderdesk.outbox.enabled", () -> "true");
    registry.add("orderdesk.outbox.poll-interval", () -> "200ms");
  }
}
