package com.orderdesk.agent;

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
  GENERAL;

  /**
   * Replies that refuse or say nothing was found. They always use the fixed template: no model
   * writes them, so injected text can never shape a refusal.
   */
  public boolean refusal() {
    return this == INJECTION_REFUSED
        || this == OTHER_PERSON_REFUSED
        || this == ORDER_NOT_FOUND
        || this == NO_ORDERS_ON_NUMBER;
  }
}
