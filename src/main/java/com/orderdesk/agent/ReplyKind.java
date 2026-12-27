package com.orderdesk.agent;

import java.util.EnumSet;
import java.util.Set;

/** What a reply must do (F10). Decided in code by {@link AgentHandler}. */
public enum ReplyKind {
  POLICY_ANSWER,
  REQUEST_RECORDED,
  SUPERSEDED_NOTED,
  NEEDS_INFO,
  ORDER_NOT_FOUND,
  NO_ORDERS_ON_NUMBER,
  INJECTION_REFUSED,
  OTHER_PERSON_REFUSED,
  GENERAL,
  // U5 action outcomes
  ORDER_STATUS,
  ORDER_UNCONFIRMED,
  CANCEL_DONE,
  CANCEL_REFUSED,
  ADDRESS_CHANGED,
  ADDRESS_REFUSED,
  ADDRESS_NEEDED,
  HANDOVER_OPENED,
  HANDOVER_ALREADY_OPEN,
  // U6 refund outcomes (template only: they state what code decided)
  REFUND_PENDING,
  REFUND_APPROVED,
  REFUND_REFUSED,
  REFUND_NOT_DELIVERED,
  REFUND_STATUS,
  /** U7 / F19: nothing could be decided in time; a person will reply (template only). */
  SAFE_FAILURE;

  private static final Set<ReplyKind> MODEL_WORDED =
      EnumSet.of(POLICY_ANSWER, GENERAL, REQUEST_RECORDED, NEEDS_INFO);

  /**
   * Replies told by the fixed template only, with no model call: refusals (injected text can never
   * shape them) and every action outcome, which states what code did (U5 Q1, U5-I6).
   */
  public boolean templateOnly() {
    return !MODEL_WORDED.contains(this);
  }
}
