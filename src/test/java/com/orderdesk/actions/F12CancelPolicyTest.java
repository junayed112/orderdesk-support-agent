package com.orderdesk.actions;

import static com.orderdesk.actions.ActionTestData.AURORA;
import static com.orderdesk.actions.ActionTestData.BYTEKART;
import static com.orderdesk.actions.ActionTestData.GREENLEAF;
import static com.orderdesk.actions.ActionTestData.order;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.orders.DataQuality;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.orders.PaymentMethod;
import org.junit.jupiter.api.Test;

/** F12: whether the policy in force allows a cancel at the order's current status (code only). */
class F12CancelPolicyTest {

  @Test
  void bytekartAllowsPlacedAndPackedWhateverThePayment() {
    assertThat(CancelPolicy.decide(order("bytekart", "ORD-1005", OrderStatus.PLACED, PaymentMethod.BKASH),
        BYTEKART.rules())).isEqualTo(ActionVerdict.ALLOWED);
    assertThat(CancelPolicy.decide(order("bytekart", "ORD-1007", OrderStatus.PACKED, PaymentMethod.CARD),
        BYTEKART.rules())).isEqualTo(ActionVerdict.ALLOWED);
  }

  @Test
  void bytekartShippedIsRefused() {
    assertThat(CancelPolicy.decide(order("bytekart", "ORD-2001", OrderStatus.SHIPPED, PaymentMethod.CARD),
        BYTEKART.rules())).isEqualTo(ActionVerdict.REFUSED);
    assertThat(CancelPolicy.decide(order("bytekart", "ORD-2002", OrderStatus.DELIVERED, PaymentMethod.CARD),
        BYTEKART.rules())).isEqualTo(ActionVerdict.REFUSED);
  }

  @Test
  void anAlreadyCancelledOrderIsDoneWithNoSecondChange() {
    assertThat(CancelPolicy.decide(order("bytekart", "ORD-1005", OrderStatus.CANCELLED, PaymentMethod.BKASH),
        BYTEKART.rules())).isEqualTo(ActionVerdict.ALREADY_DONE);
  }

  @Test
  void auroraHasNoCancelRuleSoItIsNotCovered() {
    assertThat(CancelPolicy.decide(order("aurora", "ORD-1001", OrderStatus.PLACED, PaymentMethod.CARD),
        AURORA.rules())).isEqualTo(ActionVerdict.NOT_COVERED);
  }

  @Test
  void greenleafCodBeforeDeliveryIsAllowedEvenWhenShipped() {
    assertThat(CancelPolicy.decide(order("greenleaf", "ORD-1003", OrderStatus.PLACED, PaymentMethod.COD),
        GREENLEAF.rules())).isEqualTo(ActionVerdict.ALLOWED);
    assertThat(CancelPolicy.decide(order("greenleaf", "ORD-1008", OrderStatus.SHIPPED, PaymentMethod.COD),
        GREENLEAF.rules())).isEqualTo(ActionVerdict.ALLOWED);
    assertThat(CancelPolicy.decide(order("greenleaf", "ORD-1009", OrderStatus.DELIVERED, PaymentMethod.COD),
        GREENLEAF.rules())).isEqualTo(ActionVerdict.REFUSED);
  }

  @Test
  void greenleafPrepaidIsNotCoveredByThePolicy() {
    // Q4: the policy only speaks about COD orders; a prepaid cancel goes to a person.
    assertThat(CancelPolicy.decide(order("greenleaf", "ORD-1005", OrderStatus.PACKED, PaymentMethod.BKASH),
        GREENLEAF.rules())).isEqualTo(ActionVerdict.NOT_COVERED);
  }

  @Test
  void anUndecidedOrderIsNeverCancelled() {
    assertThat(CancelPolicy.decide(
        order("bytekart", "ORD-1050", OrderStatus.PLACED, PaymentMethod.CARD, DataQuality.UNDECIDED),
        BYTEKART.rules())).isEqualTo(ActionVerdict.UNDECIDED_ORDER);
    assertThat(CancelPolicy.decide(order("bytekart", "ORD-1051", OrderStatus.UNKNOWN, PaymentMethod.CARD),
        BYTEKART.rules())).isEqualTo(ActionVerdict.UNDECIDED_ORDER);
  }

  @Test
  void noPolicyAtAllIsNotCovered() {
    assertThat(CancelPolicy.decide(order("bytekart", "ORD-1005", OrderStatus.PLACED, PaymentMethod.CARD), null))
        .isEqualTo(ActionVerdict.NOT_COVERED);
  }
}
