package com.orderdesk.inbox;

/** What an action in a webhook response was about. */
public enum ActionType {
  LOOKUP,
  CANCEL,
  ADDRESS_CHANGE,
  REFUND_REQUEST,
  HANDOVER,
  NONE
}
