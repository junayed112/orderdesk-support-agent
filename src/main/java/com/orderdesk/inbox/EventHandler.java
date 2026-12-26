package com.orderdesk.inbox;

/**
 * Decides what to say and do for one event. Runs inside the conversation turn and a transaction,
 * so it must be short and code only: no model call (U4-I6). U4 has {@code AgentHandler}.
 */
public interface EventHandler {
  HandlerResult handle(IntakeContext context);
}
