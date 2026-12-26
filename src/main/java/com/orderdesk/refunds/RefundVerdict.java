package com.orderdesk.refunds;

/** What the policy says about a refund request, decided in code (F15 rules 2-5). */
public enum RefundVerdict {
  ELIGIBLE,
  /** The policy excludes it (greenleaf food returns). The customer is told why. */
  REFUSED,
  /** No rule covers it: a person decides. */
  NOT_COVERED,
  /** The window cannot be proved from {@code order_date} (no delivery date): a person decides (U6-I7). */
  WINDOW_UNPROVEN,
  /** Placed, packed or shipped: nothing to refund yet (U6 Q4). */
  NOT_DELIVERED,
  /** Cancelled: whether money went back is a person's call (U6 Q4). */
  CANCELLED_ORDER,
  /** The order data cannot be trusted for any automatic action. */
  UNDECIDED_ORDER,
  /** The customer asked for an amount that is not the order total (U6 Q5). */
  PARTIAL_AMOUNT
}
