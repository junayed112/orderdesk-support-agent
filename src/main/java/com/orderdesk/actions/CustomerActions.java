package com.orderdesk.actions;

import com.orderdesk.inbox.IntakeContext;
import java.util.Optional;

/** The U5 customer actions, as the agent's decision step sees them. */
public interface CustomerActions {

  /**
   * Runs the action the understanding asks for, inside the conversation turn and its transaction.
   * Empty when no action applies (the U4 reply kinds then stay as they were).
   */
  Optional<ActionDecision> act(IntakeContext context);
}
