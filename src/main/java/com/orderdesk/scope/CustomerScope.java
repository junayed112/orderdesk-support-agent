package com.orderdesk.scope;

import com.orderdesk.orders.Order;
import com.orderdesk.policies.PolicyVersion;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Everything customer-facing code may know about one customer: their own orders in their own
 * tenant, and the tenant's policy version in force (null if none). Built from {@code (tenant,
 * phone)} only; nothing in a message can widen it. An order id outside the scope is "not in scope",
 * whether it exists elsewhere or not, so ids cannot be probed (U3-I5).
 */
public record CustomerScope(
    String tenant, String phoneE164, List<Order> orders, PolicyVersion policy) {

  public CustomerScope {
    orders = orders == null ? List.of() : List.copyOf(orders);
    for (Order o : orders) {
      if (!o.tenant().equals(tenant) || !o.phoneE164().equals(phoneE164)) {
        throw new IllegalArgumentException(
            "an order of another tenant or customer cannot be in this scope");
      }
    }
  }

  /** The order with this id inside the scope; empty for any other id. */
  public Optional<Order> findOrder(String orderId) {
    if (orderId == null) {
      return Optional.empty();
    }
    String id = orderId.strip().toUpperCase(Locale.ROOT);
    return orders.stream().filter(o -> o.orderId().toUpperCase(Locale.ROOT).equals(id)).findFirst();
  }

  public Set<String> orderIds() {
    Set<String> ids = new LinkedHashSet<>();
    orders.forEach(o -> ids.add(o.orderId()));
    return Collections.unmodifiableSet(ids);
  }
}
