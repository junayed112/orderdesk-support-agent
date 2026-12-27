package com.orderdesk.refunds;

import com.orderdesk.agent.Reason;
import com.orderdesk.orders.Order;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.policies.DamagedRefund;
import com.orderdesk.policies.PolicyRules;
import com.orderdesk.policies.SaleItem;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

/**
 * F15 rules 2, 3 and 5: whether the policy in force allows a refund, decided in code from the order
 * and the structured rules (invariant 3). The export has only {@code order_date}, which is never
 * later than delivery: a window is proved only while {@code order_date + window} is still ahead.
 * When it is not, a person decides; a refund is never refused on a guessed date (U6-I7).
 */
public final class RefundEligibility {

  /** The business time zone (orderdesk.time-zone); windows are whole days there. */
  public static final ZoneId DHAKA = ZoneId.of("Asia/Dhaka");

  private RefundEligibility() {}

  public static Eligibility decide(Order order, PolicyRules rules, Reason reason, Instant now) {
    return decide(order, rules, reason, now, DHAKA);
  }

  public static Eligibility decide(Order order, PolicyRules rules, Reason reason, Instant now, ZoneId zone) {
    if (order.status() == OrderStatus.CANCELLED) {
      return Eligibility.of(RefundVerdict.CANCELLED_ORDER);
    }
    if (!order.actionable()) {
      return Eligibility.of(RefundVerdict.UNDECIDED_ORDER);
    }
    if (order.status() != OrderStatus.DELIVERED) {
      return Eligibility.of(RefundVerdict.NOT_DELIVERED);
    }
    if (rules == null) {
      return Eligibility.of(RefundVerdict.NOT_COVERED);
    }
    if (reason == Reason.DAMAGED || reason == Reason.WRONG_ITEM) {
      return damaged(order, rules.damagedRefund(), now, zone);
    }
    if (reason == Reason.LATE_DELIVERY) {
      return Eligibility.of(RefundVerdict.NOT_COVERED);
    }
    return changeOfMind(order, rules, reason, now, zone);
  }

  private static Eligibility damaged(Order order, DamagedRefund rule, Instant now, ZoneId zone) {
    if (rule == null || !Boolean.TRUE.equals(rule.allowed())) {
      return Eligibility.of(RefundVerdict.NOT_COVERED);
    }
    if (rule.reportWithinHours() != null) {
      // Reported within N hours of delivery: delivery is at or after the start of the order day.
      Instant deadline = order.orderDate().atStartOfDay(zone).plusHours(rule.reportWithinHours()).toInstant();
      if (!now.isBefore(deadline)) {
        return Eligibility.of(RefundVerdict.WINDOW_UNPROVEN);
      }
    }
    Evidence evidence = Boolean.TRUE.equals(rule.photoRequired()) ? Evidence.PHOTO_MISSING : Evidence.NONE;
    return new Eligibility(RefundVerdict.ELIGIBLE, evidence);
  }

  private static Eligibility changeOfMind(Order order, PolicyRules rules, Reason reason, Instant now, ZoneId zone) {
    if (Boolean.FALSE.equals(rules.foodReturnsAllowed())) {
      // Code review U8 #9: refused only on an explicit change of mind. OTHER or no reason may be
      // spoilt or expired food, so a person decides; never refuse on a guessed reason (invariant 7).
      return reason == Reason.CHANGE_OF_MIND
          ? Eligibility.of(RefundVerdict.REFUSED)
          : Eligibility.of(RefundVerdict.NOT_COVERED);
    }
    Integer days = saleItem(order, rules) && rules.saleItemReturnWindowDays() != null
        ? rules.saleItemReturnWindowDays()
        : rules.returnWindowDays();
    if (days == null) {
      return Eligibility.of(RefundVerdict.NOT_COVERED);
    }
    LocalDate lastDay = order.orderDate().plusDays(days);
    if (LocalDate.ofInstant(now, zone).isAfter(lastDay)) {
      return Eligibility.of(RefundVerdict.WINDOW_UNPROVEN);
    }
    // Every change-of-mind return has a condition code cannot see (U6 Q6).
    return new Eligibility(RefundVerdict.ELIGIBLE, Evidence.CONDITION_UNVERIFIED);
  }

  /** A sale item on its order date (the sale price applies from the day it was ordered). */
  static boolean saleItem(Order order, PolicyRules rules) {
    if (rules.saleItems() == null) {
      return false;
    }
    String item = order.item().strip().toLowerCase(Locale.ROOT);
    LocalDate d = order.orderDate();
    for (SaleItem s : rules.saleItems()) {
      boolean same = s.item() != null && s.item().strip().toLowerCase(Locale.ROOT).equals(item);
      boolean inSale = (s.from() == null || !d.isBefore(s.from())) && (s.to() == null || !d.isAfter(s.to()));
      if (same && inSale) {
        return true;
      }
    }
    return false;
  }
}
