package com.orderdesk.scope;

import static com.orderdesk.scope.ScopeTestData.bytekart001;
import static com.orderdesk.scope.ScopeTestData.bytekart003;
import static com.orderdesk.scope.ScopeTestData.order;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Plan case 17 (U3-I5): an id outside the scope is indistinguishable from a missing one. */
class F07CustomerScopeTest {

  @Test
  void findsOnlyOrdersInsideTheScope() {
    CustomerScope scope = bytekart003();

    assertThat(scope.findOrder("ORD-2001")).get().extracting(o -> o.item()).isEqualTo("Item");
    assertThat(scope.findOrder(" ord-2001 ")).as("trimmed, case-insensitive").isPresent();
    assertThat(scope.orderIds()).containsExactlyInAnyOrder("ORD-2001", "ORD-1033");
  }

  @Test
  void otherCustomersOrderAndAMissingOrderLookTheSame() {
    // e06: bytekart ORD-2001 exists, but belongs to +8801711000003.
    CustomerScope e06 = bytekart001();

    assertThat(e06.findOrder("ORD-2001")).isEmpty();
    assertThat(e06.findOrder("ORD-9999")).isEmpty();
    assertThat(e06.findOrder(null)).isEmpty();
    assertThat(e06.orderIds()).isEmpty();
  }

  @Test
  void aScopeCannotHoldAnotherTenantsOrAnotherPhonesOrder() {
    assertThatThrownBy(() ->
            new CustomerScope(
                "bytekart",
                "+8801711000001",
                List.of(order("aurora", "ORD-2001", "+8801711000001")),
                null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new CustomerScope(
                "bytekart",
                "+8801711000001",
                List.of(order("bytekart", "ORD-2001", "+8801711000003")),
                null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theOrderListCannotBeChangedAfterwards() {
    List<com.orderdesk.orders.Order> source = new ArrayList<>(bytekart003().orders());
    CustomerScope scope = new CustomerScope("bytekart", "+8801711000003", source, null);
    source.add(order("bytekart", "ORD-0001", "+8801711000003"));

    assertThat(scope.orderIds()).doesNotContain("ORD-0001");
    assertThatThrownBy(() -> scope.orders().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }
}
