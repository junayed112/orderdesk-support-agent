package com.orderdesk.scope;

import com.orderdesk.orders.OrderRepository;
import com.orderdesk.policies.PolicyService;
import java.time.Instant;
import org.springframework.stereotype.Service;

/**
 * The only customer-facing reader of orders (enforced by {@code F07ScopeArchTest}). It loads the
 * customer's orders by {@code (tenant, phone)} and the policy in force at the given instant.
 */
@Service
public class ScopeService {

  private final OrderRepository orders;
  private final PolicyService policies;

  public ScopeService(OrderRepository orders, PolicyService policies) {
    this.orders = orders;
    this.policies = policies;
  }

  public CustomerScope load(String tenant, String phoneE164, Instant at) {
    return new CustomerScope(
        tenant,
        phoneE164,
        orders.findByCustomer(tenant, phoneE164),
        policies.inForce(tenant, at).orElse(null));
  }

  /**
   * The current row of one order in an already loaded scope (U5: the re-read after a conditional
   * update changed nothing). Read by tenant and the customer's own phone, never by id alone.
   */
  public java.util.Optional<com.orderdesk.orders.Order> reloadOrder(CustomerScope scope, String orderId) {
    return orders.findByCustomer(scope.tenant(), scope.phoneE164()).stream()
        .filter(o -> o.orderId().equals(orderId))
        .findFirst();
  }
}
