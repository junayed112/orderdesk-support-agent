package com.orderdesk.agent;

/** What the customer wants (F09). U4 decides the reply; the actions themselves are U5/U6. */
public enum Intent {
  ORDER_LOOKUP,
  CANCEL,
  ADDRESS_CHANGE,
  REFUND_REQUEST,
  HANDOVER,
  POLICY_QUESTION,
  OTHER;

  /** Intents about one order: a single scoped order is used when no id is given. */
  public boolean aboutAnOrder() {
    return this == ORDER_LOOKUP || this == CANCEL || this == ADDRESS_CHANGE || this == REFUND_REQUEST;
  }

  /** Intents that would change an order; a stale event never carries them out (U3-I4). */
  public boolean changesState() {
    return this == CANCEL || this == ADDRESS_CHANGE || this == REFUND_REQUEST;
  }
}
