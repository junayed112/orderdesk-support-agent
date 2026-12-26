package com.orderdesk.actions;

import com.orderdesk.agent.AgentTestData;
import com.orderdesk.agent.Intent;
import com.orderdesk.agent.MessageUnderstanding;
import com.orderdesk.agent.Understanding;
import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.orders.DataQuality;
import com.orderdesk.orders.Order;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.orders.PaymentMethod;
import com.orderdesk.policies.PolicyVersion;
import com.orderdesk.scope.CustomerScope;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Orders, scopes and understandings for the U5 action unit tests (policies from {@link AgentTestData}). */
final class ActionTestData {

  static final Instant NOW = Instant.parse("2026-12-21T04:00:00Z");
  static final PolicyVersion AURORA = AgentTestData.AURORA_V2;
  static final PolicyVersion BYTEKART = AgentTestData.BYTEKART_V1;
  static final PolicyVersion GREENLEAF = AgentTestData.GREENLEAF_V1;

  private ActionTestData() {}

  static Order order(String tenant, String id, OrderStatus status, PaymentMethod payment, DataQuality quality) {
    return new Order(tenant, id, "+8801711000009", "Item " + id, 1, 1000L, LocalDate.of(2026, 12, 18), status,
        payment, quality, null, "Old address 1", UUID.randomUUID(), Instant.parse("2026-12-20T00:00:00Z"));
  }

  static Order order(String tenant, String id, OrderStatus status, PaymentMethod payment) {
    return order(tenant, id, status, payment, DataQuality.CLEAN);
  }

  static CustomerScope scope(PolicyVersion policy, Order... orders) {
    return new CustomerScope(policy.tenant(), "+8801711000009", List.of(orders), policy);
  }

  static Understanding understanding(Intent intent, String orderId, String decidedBy, boolean lowConfidence) {
    return new Understanding(
        new MessageUnderstanding(ReplyLanguage.EN, intent, orderId, null, null, lowConfidence ? 0.3 : 0.9, false),
        decidedBy, false, false, lowConfidence, false);
  }
}
