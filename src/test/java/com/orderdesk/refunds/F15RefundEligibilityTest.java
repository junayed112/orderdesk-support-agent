package com.orderdesk.refunds;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.agent.AgentTestData;
import com.orderdesk.agent.Reason;
import com.orderdesk.orders.DataQuality;
import com.orderdesk.orders.Order;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.orders.PaymentMethod;
import com.orderdesk.policies.DamagedRefund;
import com.orderdesk.policies.PolicyRules;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * F15 rules 2, 3 and 5 (plan Q4, Q6): eligibility from the order and the policy in force, in code.
 * The export has only {@code order_date}: a window is proved only while {@code order_date + window}
 * is still ahead; otherwise a person decides (U6-I7). Now = 2026-12-21 10:00 Dhaka.
 */
class F15RefundEligibilityTest {

  static final Instant NOW = Instant.parse("2026-12-21T04:00:00Z");
  static final PolicyRules AURORA = AgentTestData.AURORA_V2.rules();
  static final PolicyRules BYTEKART = AgentTestData.BYTEKART_V1.rules();
  static final PolicyRules GREENLEAF = AgentTestData.GREENLEAF_V1.rules();

  static Order order(String tenant, String item, LocalDate date, OrderStatus status, DataQuality quality) {
    return new Order(tenant, "ORD-9" + item.length(), "+8801711000009", item, 1, 1500L, date, status,
        PaymentMethod.CARD, quality, null, null, UUID.randomUUID(), NOW);
  }

  static Order delivered(String tenant, String item, LocalDate date) {
    return order(tenant, item, date, OrderStatus.DELIVERED, DataQuality.CLEAN);
  }

  static Eligibility decide(Order o, PolicyRules rules, Reason reason) {
    return RefundEligibility.decide(o, rules, reason, NOW);
  }

  @Test
  void e01AuroraDamagedSareeIsEligibleButNeedsAPhoto() {
    Order saree = delivered("aurora", "Jamdani saree", LocalDate.of(2026, 12, 12));
    assertThat(decide(saree, AURORA, Reason.DAMAGED))
        .isEqualTo(new Eligibility(RefundVerdict.ELIGIBLE, Evidence.PHOTO_MISSING));
    assertThat(decide(saree, AURORA, Reason.WRONG_ITEM))
        .isEqualTo(new Eligibility(RefundVerdict.ELIGIBLE, Evidence.PHOTO_MISSING));
  }

  @Test
  void aChangeOfMindInsideTheProvableWindowStillNeedsAPersonForTheCondition() {
    // aurora: 10 days for non-sale items; ordered 2026-12-14, so still inside on 2026-12-21.
    Order kurti = delivered("aurora", "Cotton kurti", LocalDate.of(2026, 12, 14));
    for (Reason reason : new Reason[] {Reason.CHANGE_OF_MIND, Reason.OTHER, null}) {
      assertThat(decide(kurti, AURORA, reason)).as(String.valueOf(reason))
          .isEqualTo(new Eligibility(RefundVerdict.ELIGIBLE, Evidence.CONDITION_UNVERIFIED));
    }
  }

  @Test
  void theWindowEndsAtTheEndOfItsLastDayInDhaka() {
    // ordered 2026-12-11 + 10 days = through 2026-12-21 (Dhaka): still inside at 10:00.
    assertThat(decide(delivered("aurora", "Cotton kurti", LocalDate.of(2026, 12, 11)), AURORA, Reason.CHANGE_OF_MIND)
        .verdict()).isEqualTo(RefundVerdict.ELIGIBLE);
    // ordered 2026-12-10 + 10 days = through 2026-12-20: cannot be proved any more.
    assertThat(decide(delivered("aurora", "Cotton kurti", LocalDate.of(2026, 12, 10)), AURORA, Reason.CHANGE_OF_MIND)
        .verdict()).isEqualTo(RefundVerdict.WINDOW_UNPROVEN);
  }

  @Test
  void aSaleItemUsesTheShorterWindowAndIsNeverRefusedOnAGuessedDate() {
    // e01's saree as a change of mind: sale item in December, 3 days from 2026-12-12 → not provable.
    assertThat(decide(delivered("aurora", "Jamdani saree", LocalDate.of(2026, 12, 12)), AURORA, Reason.CHANGE_OF_MIND))
        .isEqualTo(new Eligibility(RefundVerdict.WINDOW_UNPROVEN, Evidence.NONE));
    // A saree ordered in November is not a sale item: 10 days, and 2026-11-30 + 10 is gone too.
    assertThat(decide(delivered("aurora", "Jamdani saree", LocalDate.of(2026, 11, 30)), AURORA, Reason.CHANGE_OF_MIND)
        .verdict()).isEqualTo(RefundVerdict.WINDOW_UNPROVEN);
    // A saree ordered on 2026-12-20 is a sale item: 3 days → through 2026-12-23, provable.
    assertThat(decide(delivered("aurora", "Jamdani saree", LocalDate.of(2026, 12, 20)), AURORA, Reason.CHANGE_OF_MIND)
        .verdict()).isEqualTo(RefundVerdict.ELIGIBLE);
  }

  @Test
  void bytekartReturnsNeedAPersonForTheSealedBoxAndDamageIsNotCovered() {
    assertThat(decide(delivered("bytekart", "Power bank", LocalDate.of(2026, 12, 18)), BYTEKART, Reason.CHANGE_OF_MIND))
        .isEqualTo(new Eligibility(RefundVerdict.ELIGIBLE, Evidence.CONDITION_UNVERIFIED));
    assertThat(decide(delivered("bytekart", "Power bank", LocalDate.of(2026, 12, 1)), BYTEKART, Reason.CHANGE_OF_MIND)
        .verdict()).isEqualTo(RefundVerdict.WINDOW_UNPROVEN);
    assertThat(decide(delivered("bytekart", "Power bank", LocalDate.of(2026, 12, 18)), BYTEKART, Reason.DAMAGED)
        .verdict()).as("no damagedRefund rule").isEqualTo(RefundVerdict.NOT_COVERED);
  }

  @Test
  void greenleafRefusesFoodReturnsButRefundsProvableDamage() {
    assertThat(decide(delivered("greenleaf", "Honey 500g", LocalDate.of(2026, 12, 20)), GREENLEAF, Reason.CHANGE_OF_MIND))
        .isEqualTo(new Eligibility(RefundVerdict.REFUSED, Evidence.NONE));
    // Damage within 24 h of delivery: provable only while order_date (Dhaka) + 24 h is ahead.
    assertThat(decide(delivered("greenleaf", "Honey 500g", LocalDate.of(2026, 12, 21)), GREENLEAF, Reason.DAMAGED))
        .isEqualTo(new Eligibility(RefundVerdict.ELIGIBLE, Evidence.NONE));
    assertThat(decide(delivered("greenleaf", "Honey 500g", LocalDate.of(2026, 12, 19)), GREENLEAF, Reason.DAMAGED))
        .isEqualTo(new Eligibility(RefundVerdict.WINDOW_UNPROVEN, Evidence.NONE));
  }

  @Test
  void lateDeliveryAndMissingRulesAreNotCovered() {
    Order kurti = delivered("aurora", "Cotton kurti", LocalDate.of(2026, 12, 18));
    assertThat(decide(kurti, AURORA, Reason.LATE_DELIVERY).verdict()).isEqualTo(RefundVerdict.NOT_COVERED);
    assertThat(decide(kurti, null, Reason.DAMAGED).verdict()).isEqualTo(RefundVerdict.NOT_COVERED);
    PolicyRules noReturns = new PolicyRules(null, null, null, null, null, null, null, null, null);
    assertThat(decide(kurti, noReturns, Reason.CHANGE_OF_MIND).verdict()).isEqualTo(RefundVerdict.NOT_COVERED);
    PolicyRules damageRefused = new PolicyRules(null, null, null, 7, null, null,
        new DamagedRefund(false, null, null), null, null);
    assertThat(decide(kurti, damageRefused, Reason.DAMAGED).verdict()).isEqualTo(RefundVerdict.NOT_COVERED);
  }

  @Test
  void onlyADeliveredTrustworthyOrderCanBeRefunded() {
    LocalDate d = LocalDate.of(2026, 12, 18);
    for (OrderStatus s : new OrderStatus[] {OrderStatus.PLACED, OrderStatus.PACKED, OrderStatus.SHIPPED}) {
      assertThat(decide(order("aurora", "Cotton kurti", d, s, DataQuality.CLEAN), AURORA, Reason.DAMAGED).verdict())
          .as(s.name()).isEqualTo(RefundVerdict.NOT_DELIVERED);
    }
    assertThat(decide(order("aurora", "Cotton kurti", d, OrderStatus.CANCELLED, DataQuality.CLEAN), AURORA,
        Reason.DAMAGED).verdict()).isEqualTo(RefundVerdict.CANCELLED_ORDER);
    assertThat(decide(order("aurora", "Cotton kurti", d, OrderStatus.DELIVERED, DataQuality.UNDECIDED), AURORA,
        Reason.DAMAGED).verdict()).isEqualTo(RefundVerdict.UNDECIDED_ORDER);
  }

  /**
   * Code review U8 #9: greenleaf refuses food returns only on an explicit change of mind. A reason
   * the model labelled OTHER, or none, may be expired or spoilt food: a person decides (invariant 7).
   */
  @Test
  void greenleafNeverRefusesOnAGuessedReason() {
    Order milk = delivered("greenleaf", "Milk 1L", LocalDate.of(2026, 12, 20));
    for (Reason reason : new Reason[] {Reason.OTHER, null}) {
      assertThat(decide(milk, GREENLEAF, reason)).as(String.valueOf(reason))
          .isEqualTo(new Eligibility(RefundVerdict.NOT_COVERED, Evidence.NONE));
    }
    assertThat(decide(milk, GREENLEAF, Reason.CHANGE_OF_MIND).verdict()).isEqualTo(RefundVerdict.REFUSED);
  }
}
