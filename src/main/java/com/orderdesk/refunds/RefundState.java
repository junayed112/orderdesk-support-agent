package com.orderdesk.refunds;

/** The lifecycle of a refund (plan, stateDiagram). Only F16 leaves PENDING_APPROVAL (U6-I5). */
public enum RefundState {
  PENDING_APPROVAL,
  APPROVED,
  REJECTED,
  /** Claimed by a worker; committed before the provider is called (U6-I2). */
  SENDING,
  SUCCEEDED,
  FAILED;

  public boolean isFinal() {
    return this == REJECTED || this == SUCCEEDED || this == FAILED;
  }
}
