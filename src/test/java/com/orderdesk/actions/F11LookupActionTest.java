package com.orderdesk.actions;

import static com.orderdesk.actions.ActionTestData.AURORA;
import static com.orderdesk.actions.ActionTestData.BYTEKART;
import static com.orderdesk.actions.ActionTestData.GREENLEAF;
import static com.orderdesk.actions.ActionTestData.order;
import static com.orderdesk.actions.ActionTestData.scope;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.agent.Fact;
import com.orderdesk.agent.ReplyKind;
import com.orderdesk.handover.HandoverReason;
import com.orderdesk.inbox.ActionOutcome;
import com.orderdesk.inbox.ActionType;
import com.orderdesk.orders.DataQuality;
import com.orderdesk.orders.Order;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.orders.PaymentMethod;
import org.junit.jupiter.api.Test;

/** F11: the lookup decision in code, from the order and the policy in force. */
class F11LookupActionTest {

  @Test
  void e09APlacedGreenleafOrderCarriesItsStatusAndTheDeliveryEstimate() {
    Order honey = order("greenleaf", "ORD-2003", OrderStatus.PLACED, PaymentMethod.COD);

    ActionDecision d = LookupAction.decide(honey, scope(GREENLEAF, honey));

    assertThat(d.action().type()).isEqualTo(ActionType.LOOKUP);
    assertThat(d.action().orderId()).isEqualTo("ORD-2003");
    assertThat(d.action().result()).isEqualTo(ActionOutcome.DONE);
    assertThat(d.kind()).isEqualTo(ReplyKind.ORDER_STATUS);
    assertThat(d.handover()).isNull();
    Fact status = d.facts().stream().filter(f -> f.key().equals("orderStatus")).findFirst().orElseThrow();
    assertThat(status.params()).containsEntry("status", "PLACED").containsEntry("item", "Item ORD-2003");
    Fact delivery = d.facts().stream().filter(f -> f.key().equals("delivery")).findFirst().orElseThrow();
    assertThat(delivery.numbers()).contains(2, 3, 4, 6);
  }

  @Test
  void aDeliveredOrderGetsNoDeliveryEstimate() {
    Order done = order("greenleaf", "ORD-2004", OrderStatus.DELIVERED, PaymentMethod.COD);

    ActionDecision d = LookupAction.decide(done, scope(GREENLEAF, done));

    assertThat(d.kind()).isEqualTo(ReplyKind.ORDER_STATUS);
    assertThat(d.facts()).extracting(Fact::key).containsExactly("orderStatus");
  }

  @Test
  void aBrandWithoutADeliveryEstimateGetsTheStatusOnly() {
    Order monitor = order("bytekart", "ORD-2001", OrderStatus.SHIPPED, PaymentMethod.CARD);

    ActionDecision d = LookupAction.decide(monitor, scope(BYTEKART, monitor));

    assertThat(d.facts()).extracting(Fact::key).containsExactly("orderStatus");
    assertThat(d.facts().get(0).params()).containsEntry("status", "SHIPPED");
  }

  @Test
  void anUndecidedOrderStatesNoStatusAndIsHandedOver() {
    Order unsure = order("aurora", "ORD-1032", OrderStatus.UNKNOWN, PaymentMethod.CARD, DataQuality.UNDECIDED);

    ActionDecision d = LookupAction.decide(unsure, scope(AURORA, unsure));

    assertThat(d.action().result()).isEqualTo(ActionOutcome.HANDED_OVER);
    assertThat(d.kind()).isEqualTo(ReplyKind.ORDER_UNCONFIRMED);
    assertThat(d.handover()).isEqualTo(HandoverReason.UNDECIDED_ORDER);
    assertThat(d.facts()).noneMatch(f -> f.key().equals("orderStatus"));
  }

  @Test
  void anUnknownPaymentIsNotActionableEither() {
    Order unsure = order("aurora", "ORD-1040", OrderStatus.PLACED, PaymentMethod.UNKNOWN, DataQuality.FIXED);

    assertThat(LookupAction.decide(unsure, scope(AURORA, unsure)).handover()).isEqualTo(HandoverReason.UNDECIDED_ORDER);
  }
}
