package com.orderdesk.refunds;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** F15 rule 4 (plan Q5): a money amount in the message that is not the order total → a person. */
class F15PartialAmountTest {

  @Test
  void noAmountOrTheFullTotalIsAFullRefund() {
    assertThat(PartialAmount.asked("Amar saree ta te ekta chhera ache, taka ferot chai. ORD-2001", 6800)).isFalse();
    assertThat(PartialAmount.asked("Order ORD-2001, full refund please", 6800)).isFalse();
    assertThat(PartialAmount.asked("refund my 6800 taka for ORD-2001", 6800)).isFalse();
    assertThat(PartialAmount.asked("refund BDT 6,800 please", 6800)).isFalse();
    assertThat(PartialAmount.asked("৬৮০০ টাকা ফেরত চাই", 6800)).isFalse();
  }

  @Test
  void anotherAmountIsPartial() {
    assertThat(PartialAmount.asked("just refund 500 taka for ORD-2001", 6800)).isTrue();
    assertThat(PartialAmount.asked("refund tk 2000 please", 6800)).isTrue();
    assertThat(PartialAmount.asked("৳1500 ferot din", 6800)).isTrue();
    assertThat(PartialAmount.asked("BDT 3,400 back please", 6800)).isTrue();
    assertThat(PartialAmount.asked("৫০০ টাকা ফেরত চাই", 6800)).isTrue();
  }

  /** Code review U8 #3: a digit next to the money word is not a word boundary, and still counts. */
  @Test
  void aNumberTouchingTheMoneyWordIsStillAnAmount() {
    assertThat(PartialAmount.asked("please refund 500tk only", 1800)).isTrue();
    assertThat(PartialAmount.asked("tk500 ferot din", 1800)).isTrue();
    assertThat(PartialAmount.asked("BDT500 back please", 1800)).isTrue();
    assertThat(PartialAmount.asked("500taka ferot chai", 1800)).isTrue();
    assertThat(PartialAmount.asked("Tk.500 only", 1800)).isTrue();
    assertThat(PartialAmount.asked("refund 1800tk", 1800)).isFalse();
    assertThat(PartialAmount.asked("ORD-2001 refund, 3 days old, no stock", 1800)).isFalse();
  }

  @Test
  void numbersThatAreNotMoneyDoNotCount() {
    assertThat(PartialAmount.asked("ORD-2001 arrived 2 days late, refund please", 6800)).isFalse();
    assertThat(PartialAmount.asked("my number is 01711000001, refund ORD-2001", 6800)).isFalse();
  }
}
