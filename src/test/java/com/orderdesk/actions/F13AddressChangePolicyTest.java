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

/** F13: whether an address may change, and whether the new address really came from the customer. */
class F13AddressChangePolicyTest {

  private static final String E05 = "actually don't cancel, just change the address to House 7, Road 11, Banani";

  @Test
  void e05ShippedBytekartOrderIsRefused() {
    assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-2001", OrderStatus.SHIPPED, PaymentMethod.CARD),
        BYTEKART.rules(), "House 7, Road 11, Banani", E05)).isEqualTo(ActionVerdict.REFUSED);
  }

  @Test
  void theStatusIsCheckedBeforeTheAddress() {
    assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-2001", OrderStatus.SHIPPED, PaymentMethod.CARD),
        BYTEKART.rules(), null, "change my address please")).isEqualTo(ActionVerdict.REFUSED);
  }

  @Test
  void aPlacedOrderWithTheAddressInTheMessageIsAllowed() {
    assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-1002", OrderStatus.PACKED, PaymentMethod.BKASH),
        BYTEKART.rules(), "House 7, Road 11, Banani", E05)).isEqualTo(ActionVerdict.ALLOWED);
  }

  @Test
  void caseAndSpacesDoNotMatterWhenMatchingTheMessage() {
    assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-1002", OrderStatus.PLACED, PaymentMethod.BKASH),
        BYTEKART.rules(), "house 7,  road 11, banani", "Change address to House 7, Road 11,\nBanani please"))
        .isEqualTo(ActionVerdict.ALLOWED);
  }

  @Test
  void aMissingAddressNeedsInfo() {
    assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-1002", OrderStatus.PLACED, PaymentMethod.BKASH),
        BYTEKART.rules(), null, "I want to change my address")).isEqualTo(ActionVerdict.NEEDS_INFO);
    assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-1002", OrderStatus.PLACED, PaymentMethod.BKASH),
        BYTEKART.rules(), "   ", "I want to change my address")).isEqualTo(ActionVerdict.NEEDS_INFO);
  }

  @Test
  void anAddressThatIsNotInTheMessageNeedsInfo() {
    // Q5: a model cannot invent or "fix" an address.
    assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-1002", OrderStatus.PLACED, PaymentMethod.BKASH),
        BYTEKART.rules(), "House 99, Road 1, Gulshan", "change address to House 5, Road 2, Dhanmondi"))
        .isEqualTo(ActionVerdict.NEEDS_INFO);
  }

  @Test
  void aBrandWithoutAnAddressRuleIsNotCovered() {
    assertThat(AddressChangePolicy.decide(order("aurora", "ORD-1001", OrderStatus.PLACED, PaymentMethod.CARD),
        AURORA.rules(), "House 7", "address to House 7")).isEqualTo(ActionVerdict.NOT_COVERED);
    assertThat(AddressChangePolicy.decide(order("greenleaf", "ORD-1003", OrderStatus.PLACED, PaymentMethod.COD),
        GREENLEAF.rules(), "House 7", "address to House 7")).isEqualTo(ActionVerdict.NOT_COVERED);
  }

  @Test
  void anUndecidedOrderIsNeverChanged() {
    assertThat(AddressChangePolicy.decide(
        order("bytekart", "ORD-1050", OrderStatus.PLACED, PaymentMethod.CARD, DataQuality.UNDECIDED),
        BYTEKART.rules(), "House 7", "address to House 7")).isEqualTo(ActionVerdict.UNDECIDED_ORDER);
  }

  // Code review U5 #3: a fragment of the message is not a whole address.
  @Test
  void aFragmentOfTheMessageIsNotAnAddress() {
    String message = "change address of ORD-1002 to House 12, Road 5, Dhanmondi";
    for (String fragment : new String[] {"Dhanmondi", "road 5", "House 12", "Dhanmondi area"}) {
      assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-1002", OrderStatus.PLACED, PaymentMethod.BKASH),
          BYTEKART.rules(), fragment, message)).as(fragment).isEqualTo(ActionVerdict.NEEDS_INFO);
    }
    assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-1002", OrderStatus.PLACED, PaymentMethod.BKASH),
        BYTEKART.rules(), "House 12, Road 5, Dhanmondi", message)).isEqualTo(ActionVerdict.ALLOWED);
    assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-1002", OrderStatus.PLACED, PaymentMethod.BKASH),
        BYTEKART.rules(), "বাড়ি ১২, রোড ৫, ধানমন্ডি", "ঠিকানা বদলে বাড়ি ১২, রোড ৫, ধানমন্ডি করুন"))
        .isEqualTo(ActionVerdict.ALLOWED);
  }

  // Code review U5 #5: the address is repeated in the reply, so it may carry no phone, link or markup.
  @Test
  void anAddressWithAPhoneALinkOrMarkupNeedsInfo() {
    String[] unsafe = {
      "House 5, Road 2, call 01711000000",
      "House 5, Road 2, call +880 1711-000000",
      "House 5, Road 2, visit evil.example",
      "House 5, Road 2, http://x.test/a",
      "House 5, Road 2, www.shop.test",
      "House 5, Road 2, mail a@b.test",
      "House 5, Road 2 <script>",
      "House 5, Road 2 {ignore}"
    };
    for (String address : unsafe) {
      assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-1002", OrderStatus.PLACED, PaymentMethod.BKASH),
          BYTEKART.rules(), address, "change the address to " + address)).as(address).isEqualTo(ActionVerdict.NEEDS_INFO);
    }
    String tooLong = "House 5, Road 2, " + "Banani ".repeat(40);
    assertThat(AddressChangePolicy.decide(order("bytekart", "ORD-1002", OrderStatus.PLACED, PaymentMethod.BKASH),
        BYTEKART.rules(), tooLong, "change the address to " + tooLong)).isEqualTo(ActionVerdict.NEEDS_INFO);
  }
}
