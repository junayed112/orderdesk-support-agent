package com.orderdesk.actions;

/** What the policy in force says about a requested order change (code only, U5-I2). */
public enum ActionVerdict {
  ALLOWED,
  /** Already in the requested state: report DONE, write nothing. */
  ALREADY_DONE,
  REFUSED,
  /** The policy has no rule for it: a person decides. */
  NOT_COVERED,
  /** The order's data cannot be trusted (UNDECIDED, or status/payment UNKNOWN). */
  UNDECIDED_ORDER,
  /** Something the customer must send first (a new address). */
  NEEDS_INFO
}
