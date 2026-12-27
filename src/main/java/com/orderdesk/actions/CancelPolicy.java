package com.orderdesk.actions;

import com.orderdesk.orders.Order;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.orders.PaymentMethod;
import com.orderdesk.policies.PolicyRules;

/** F12: may this order be cancelled under the policy in force? Pure: no database, no model. */
public final class CancelPolicy {

  private CancelPolicy() {}

  /** {@code rules} may be null (no policy in force): then it is not covered. */
  public static ActionVerdict decide(Order order, PolicyRules rules) {
    if (!order.actionable()) {
      return ActionVerdict.UNDECIDED_ORDER;
    }
    if (order.status() == OrderStatus.CANCELLED) {
      return ActionVerdict.ALREADY_DONE;
    }
    if (rules == null || rules.cancelAllowedStatuses() == null) {
      return ActionVerdict.NOT_COVERED;
    }
    if (!rules.cancelAllowedStatuses().contains(order.status())) {
      return ActionVerdict.REFUSED;
    }
    if (Boolean.TRUE.equals(rules.cancelRequiresCod()) && order.payment() != PaymentMethod.COD) {
      // The policy only speaks about COD orders (U5 Q4).
      return ActionVerdict.NOT_COVERED;
    }
    return ActionVerdict.ALLOWED;
  }
}
