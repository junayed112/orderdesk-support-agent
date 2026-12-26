package com.orderdesk.actions;

import com.orderdesk.agent.Fact;
import com.orderdesk.agent.PolicyFacts;
import com.orderdesk.agent.ReplyKind;
import com.orderdesk.handover.HandoverReason;
import com.orderdesk.inbox.ActionOutcome;
import com.orderdesk.inbox.ActionResult;
import com.orderdesk.inbox.ActionType;
import com.orderdesk.inbox.EventStatus;
import com.orderdesk.orders.Order;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.scope.CustomerScope;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** F11: an order's status, and the policy's delivery estimate while it is on its way. Pure. */
public final class LookupAction {

  private static final Set<OrderStatus> ON_ITS_WAY = EnumSet.of(OrderStatus.PLACED, OrderStatus.PACKED,
      OrderStatus.SHIPPED);

  private LookupAction() {}

  public static ActionDecision decide(Order order, CustomerScope scope) {
    if (!order.actionable()) {
      return new ActionDecision(
          new ActionResult(ActionType.LOOKUP, order.orderId(), ActionOutcome.HANDED_OVER, null),
          ReplyKind.ORDER_UNCONFIRMED, List.of(), HandoverReason.UNDECIDED_ORDER, EventStatus.PROCESSED);
    }
    List<Fact> facts = new ArrayList<>();
    facts.add(new Fact("orderStatus", Map.of("item", order.item(), "status", order.status().name()), List.of()));
    if (ON_ITS_WAY.contains(order.status())) {
      PolicyFacts.of(scope.policy(), scope.orders()).stream()
          .filter(f -> f.key().equals("delivery"))
          .forEach(facts::add);
    }
    return new ActionDecision(
        new ActionResult(ActionType.LOOKUP, order.orderId(), ActionOutcome.DONE, null),
        ReplyKind.ORDER_STATUS, facts, null, EventStatus.PROCESSED);
  }
}
