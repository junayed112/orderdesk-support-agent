package com.orderdesk.handover;

/** Why a person takes over (F14). The first reason opens the handover; later ones become notes. */
public enum HandoverReason {
  CUSTOMER_ASKED,
  LOW_CONFIDENCE,
  UNDECIDED_ORDER,
  POLICY_NOT_COVERED,
  LATE_MESSAGE,
  MODEL_DOWN,
  /** Not opened in U5: a failed reply check already sends a safe template (U5 Q3, U7). */
  GUARD_FAILED,
  /** U6: the payment provider refused or kept failing a refund; a person finishes it. */
  PAYMENT_FAILED,
  /** U7 / F19: the message could not be handled (time budget or an internal error). */
  SYSTEM_FAULT
}
