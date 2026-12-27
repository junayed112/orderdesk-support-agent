package com.orderdesk.actions;

import com.orderdesk.agent.Understanding;
import java.util.Optional;

/** The checks every state-changing request passes before the policy is even asked, in order. */
public final class ActionGates {

  private ActionGates() {}

  public static Optional<ActionGate> check(Understanding understanding, boolean handoverOpen) {
    if (handoverOpen) {
      return Optional.of(ActionGate.HANDOVER_OPEN);
    }
    if (understanding.decidedBy() == null || understanding.decidedBy().startsWith("fallback:")) {
      return Optional.of(ActionGate.MODEL_DOWN);
    }
    if (understanding.lowConfidence()) {
      return Optional.of(ActionGate.LOW_CONFIDENCE);
    }
    return Optional.empty();
  }
}
