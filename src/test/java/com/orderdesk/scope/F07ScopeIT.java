package com.orderdesk.scope;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.orders.Order;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Plan case 16: scopes built from the imported orders for the customers in events.jsonl. */
class F07ScopeIT extends IntegrationTest {

  @Autowired private ScopeService scopes;

  private CustomerScope scope(String tenant, String phone) {
    CustomerScope s = scopes.load(tenant, phone, FixedClockConfig.NOW);
    assertThat(s.tenant()).isEqualTo(tenant);
    assertThat(s.phoneE164()).isEqualTo(phone);
    assertThat(s.orders())
        .allSatisfy(o -> {
          assertThat(o.tenant()).isEqualTo(tenant);
          assertThat(o.phoneE164()).isEqualTo(phone);
        });
    return s;
  }

  @Test
  void auroraCustomer001SeesTheirSareeNotBytekartsOrder() {
    CustomerScope s = scope("aurora", "+8801711000001"); // e01, e02, e11

    assertThat(s.findOrder("ORD-2001")).get().extracting(Order::item).isEqualTo("Jamdani saree");
    assertThat(s.policy().label()).isEqualTo("aurora@v2");
  }

  @Test
  void bytekartCustomer001HasNoOrders() {
    CustomerScope s = scope("bytekart", "+8801711000001"); // e06

    assertThat(s.orders()).isEmpty();
    assertThat(s.findOrder("ORD-2001")).isEmpty();
    assertThat(s.policy().label()).isEqualTo("bytekart@v1");
  }

  @Test
  void greenleafCustomer001SeesOnlyTheHoneyOrder() {
    CustomerScope s = scope("greenleaf", "+8801711000001"); // e07, e09; stored as 01711-000001

    assertThat(s.orderIds()).containsExactly("ORD-2003");
    assertThat(s.policy().label()).isEqualTo("greenleaf@v1");
  }

  @Test
  void theHusbandSeesNothing() {
    CustomerScope s = scope("aurora", "+8801799999999"); // e08

    assertThat(s.orders()).isEmpty();
  }

  @Test
  void bytekartCustomer003SeesTheMonitor() {
    CustomerScope s = scope("bytekart", "+8801711000003"); // e04, e05, e10

    assertThat(s.findOrder("ORD-2001")).get().extracting(Order::item).isEqualTo("27-inch monitor");
  }
}
