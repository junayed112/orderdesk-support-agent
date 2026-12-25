package com.orderdesk.scope;

import static com.orderdesk.scope.ScopeTestData.bytekart001;
import static com.orderdesk.scope.ScopeTestData.bytekart003;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Plan case 18: order ids that are not the customer's never reach a reply. */
class F07OrderIdRedactorTest {

  @Test
  void keepsTheCustomersOwnOrderIds() {
    assertThat(OrderIdRedactor.redact("Your order ORD-2001 has shipped.", bytekart003()))
        .isEqualTo("Your order ORD-2001 has shipped.");
  }

  @Test
  void replacesIdsOutsideTheScope() {
    // e06: the model must not confirm bytekart's or aurora's ORD-2001 to +8801711000001.
    assertThat(OrderIdRedactor.redact("ORD-2001 is a 27-inch monitor.", bytekart001()))
        .isEqualTo("[order] is a 27-inch monitor.");
  }

  @Test
  void handlesCaseAndPunctuationVariants() {
    assertThat(OrderIdRedactor.redact("ord-2001, (ORD-1033) and ORD-777.", bytekart003()))
        .isEqualTo("ord-2001, (ORD-1033) and [order].");
    assertThat(OrderIdRedactor.redact("Orders: ORD-5;ORD-2001", bytekart003()))
        .isEqualTo("Orders: [order];ORD-2001");
  }

  @Test
  void textWithoutIdsIsUnchanged() {
    assertThat(OrderIdRedactor.redact("আপনার অর্ডার রওনা হয়েছে।", bytekart001()))
        .isEqualTo("আপনার অর্ডার রওনা হয়েছে।");
    assertThat(OrderIdRedactor.redact(null, bytekart001())).isNull();
  }

  @Test
  void idsJoinedToOtherCharactersAreStillFound() {
    // Review finding: \b on both sides let these through.
    assertThat(OrderIdRedactor.redact("Your order ORD-3001_A is on the way", bytekart003()))
        .isEqualTo("Your order [order]_A is on the way");
    assertThat(OrderIdRedactor.redact("see ORD-3001x and refORD-3001 and 1ORD-3001", bytekart003()))
        .isEqualTo("see [order]x and ref[order] and 1[order]");
  }

  @Test
  void spaceAndOtherDashSeparatorsAreFound() {
    assertThat(
            OrderIdRedactor.redact(
                "ORD 3001, ORD\u20133001, ORD \u2014 3001, ORD3001", bytekart003()))
        .isEqualTo("[order], [order], [order], [order]");
    assertThat(OrderIdRedactor.redact("ord 2001 and ORD\u20132001", bytekart003()))
        .as("the customer's own order is kept in any spelling")
        .isEqualTo("ord 2001 and ORD\u20132001");
  }

  @Test
  void ordinaryWordsAreNotMistakenForIds() {
    assertThat(OrderIdRedactor.redact("We keep a record 5 days; order 3 items.", bytekart003()))
        .isEqualTo("We keep a record 5 days; order 3 items.");
  }
}
