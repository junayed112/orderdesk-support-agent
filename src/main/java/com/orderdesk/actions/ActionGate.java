package com.orderdesk.actions;

import com.orderdesk.handover.HandoverReason;

/** Why a state-changing request is not carried out, whatever the policy says (U5-I3). */
public enum ActionGate {
  /** A person already has the conversation: add a note, change nothing. */
  HANDOVER_OPEN(null),
  /** Decided by the keyword rules, not a model (U5 Q2). */
  MODEL_DOWN(HandoverReason.MODEL_DOWN),
  LOW_CONFIDENCE(HandoverReason.LOW_CONFIDENCE);

  private final HandoverReason reason;

  ActionGate(HandoverReason reason) {
    this.reason = reason;
  }

  /** The handover reason to open with; null when one is already open. */
  public HandoverReason reason() {
    return reason;
  }
}
