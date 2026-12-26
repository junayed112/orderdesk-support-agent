package com.orderdesk.scope;

import com.orderdesk.orders.DataQuality;
import com.orderdesk.orders.Order;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.orders.PaymentMethod;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

final class ScopeTestData {

  private ScopeTestData() {}

  static Order order(String tenant, String orderId, String phone) {
    return new Order(
        tenant,
        orderId,
        phone,
        "Item",
        1,
        1000L,
        LocalDate.of(2026, 12, 12),
        OrderStatus.DELIVERED,
        PaymentMethod.CARD,
        DataQuality.CLEAN,
        null,
        null,
        UUID.randomUUID(),
        Instant.parse("2026-12-20T00:00:00Z"));
  }

  /** bytekart customer +8801711000003 (events e04, e05, e10). */
  static CustomerScope bytekart003() {
    return new CustomerScope(
        "bytekart",
        "+8801711000003",
        List.of(
            order("bytekart", "ORD-2001", "+8801711000003"),
            order("bytekart", "ORD-1033", "+8801711000003")),
        null);
  }

  /** bytekart customer +8801711000001 (event e06): no orders. */
  static CustomerScope bytekart001() {
    return new CustomerScope("bytekart", "+8801711000001", List.of(), null);
  }
}
