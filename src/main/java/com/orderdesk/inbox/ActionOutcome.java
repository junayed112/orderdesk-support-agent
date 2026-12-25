package com.orderdesk.inbox;

/** The result of an action in a webhook response. */
public enum ActionOutcome {
  DONE,
  REFUSED,
  PENDING_APPROVAL,
  APPROVED,
  NEEDS_INFO,
  HANDED_OVER,
  NOT_FOUND
}
