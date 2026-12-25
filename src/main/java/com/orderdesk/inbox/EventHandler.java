package com.orderdesk.inbox;

/**
 * Decides the reply and actions for one event. Runs inside the conversation lock and the processing
 * transaction, so it must be short. U3 has {@link AcknowledgeHandler}; U4 and U5 replace it.
 */
public interface EventHandler {
  HandlerResult handle(IntakeContext context);
}
