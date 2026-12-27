package com.orderdesk.actions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.orders.OrderActionRepository;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.support.ActionsIntegrationTest;
import com.orderdesk.support.FixedClockConfig;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * F12 through the webhook. Customers: bytekart ORD-1005 (+8801766126116), ORD-1033 (+8801716480894),
 * ORD-1051 (+8801718302983); aurora ORD-1001 (+8801716252221); greenleaf ORD-1003 (+8801748870700),
 * ORD-1005 (+8801778106871), ORD-1000 (+8801788590039).
 */
class F12CancelIT extends ActionsIntegrationTest {

  @Autowired private OrderActionRepository orderActions;

  @Test
  void anAllowedCancelIsStoredAndAuditedAndASecondOneChangesNothing() {
    assumeStatus("bytekart", "ORD-1005", "PLACED", null);
    understands("cancel ORD-1005", "EN", "CANCEL", "ORD-1005");

    JsonNode first = send("u5-c-1005a", "bytekart", "+8801766126116", 1, "please cancel ORD-1005");

    action(first, "CANCEL", "ORD-1005", "DONE");
    assertThat(text(first)).contains("ORD-1005");
    assertThat(status("bytekart", "ORD-1005")).isEqualTo("CANCELLED");
    Map<String, Object> a = audit("bytekart", "action.cancel", "ORD-1005");
    assertThat(a.get("result")).isEqualTo("DONE");
    assertThat(a.get("policy_version")).isEqualTo("bytekart@v1");
    assertThat(a.get("actor_type")).isEqualTo("RULE");
    Map<String, Object> changed = audit("bytekart", "order.status_changed", "ORD-1005");
    assertThat((String) changed.get("output")).contains("\"from\": \"PLACED\"").contains("\"to\": \"CANCELLED\"");
    assertThat(changed.get("subject_type")).isEqualTo("ORDER");

    JsonNode again = send("u5-c-1005b", "bytekart", "+8801766126116", 2, "cancel ORD-1005 again please");

    action(again, "CANCEL", "ORD-1005", "DONE");
    assertThat(count("select count(*) from audit_entry where tenant = 'bytekart' and action = 'order.status_changed'"
        + " and subject_id = 'ORD-1005'")).as("idempotent: one status change").isEqualTo(1);
  }

  @Test
  void aShippedBytekartOrderIsRefusedWithThePolicyWording() {
    assumeStatus("bytekart", "ORD-1033", "SHIPPED", null);
    understands("cancel ORD-1033", "EN", "CANCEL", "ORD-1033");

    JsonNode r = send("u5-c-1033", "bytekart", "+8801716480894", 1, "cancel ORD-1033");

    action(r, "CANCEL", "ORD-1033", "REFUSED");
    assertThat(text(r)).containsIgnoringCase("refuse the delivery").containsIgnoringCase("return");
    assertThat(status("bytekart", "ORD-1033")).isEqualTo("SHIPPED");
    Map<String, Object> a = audit("bytekart", "action.cancel", "ORD-1033");
    assertThat(a.get("result")).isEqualTo("REFUSED");
    assertThat(a.get("policy_version")).isEqualTo("bytekart@v1");
    assertThat((String) a.get("output")).contains("SHIPPED");
  }

  @Test
  void auroraHasNoCancelRuleSoAPersonDecides() {
    assumeStatus("aurora", "ORD-1001", "PLACED", null);
    understands("cancel ORD-1001", "EN", "CANCEL", "ORD-1001");

    JsonNode r = send("u5-c-a1001", "aurora", "+8801716252221", 1, "cancel ORD-1001 please");

    action(r, "CANCEL", "ORD-1001", "HANDED_OVER");
    assertThat(status("aurora", "ORD-1001")).isEqualTo("PLACED");
    assertThat(handovers("aurora", "+8801716252221")).singleElement()
        .satisfies(h -> assertThat(h.get("reason")).isEqualTo("POLICY_NOT_COVERED"));
    assertThat(audit("aurora", "action.cancel", "ORD-1001").get("result")).isEqualTo("HANDED_OVER");
  }

  @Test
  void greenleafCancelsACodOrderBeforeDelivery() {
    assumeStatus("greenleaf", "ORD-1003", "PLACED", "COD");
    understands("cancel ORD-1003", "EN", "CANCEL", "ORD-1003");

    JsonNode r = send("u5-c-g1003", "greenleaf", "+8801748870700", 1, "cancel ORD-1003");

    action(r, "CANCEL", "ORD-1003", "DONE");
    assertThat(status("greenleaf", "ORD-1003")).isEqualTo("CANCELLED");
  }

  @Test
  void greenleafHandsAPrepaidCancelOver() {
    assumeStatus("greenleaf", "ORD-1005", "PACKED", "BKASH");
    understands("cancel ORD-1005", "EN", "CANCEL", "ORD-1005");

    JsonNode r = send("u5-c-g1005", "greenleaf", "+8801778106871", 1, "please cancel ORD-1005");

    action(r, "CANCEL", "ORD-1005", "HANDED_OVER");
    assertThat(status("greenleaf", "ORD-1005")).isEqualTo("PACKED");
    assertThat(handovers("greenleaf", "+8801778106871")).singleElement()
        .satisfies(h -> assertThat(h.get("reason")).isEqualTo("POLICY_NOT_COVERED"));
  }

  @Test
  void aLowConfidenceCancelIsHandedOverEvenWhenThePolicyWouldAllowIt() {
    assumeStatus("greenleaf", "ORD-1000", "PACKED", "COD");
    understands("cancel maybe ORD-1000", "EN", "CANCEL", "ORD-1000", null, 0.3);

    JsonNode r = send("u5-c-g1000", "greenleaf", "+8801788590039", 1, "cancel maybe ORD-1000 or not, not sure");

    action(r, "CANCEL", "ORD-1000", "HANDED_OVER");
    assertThat(status("greenleaf", "ORD-1000")).isEqualTo("PACKED");
    assertThat(handovers("greenleaf", "+8801788590039")).singleElement()
        .satisfies(h -> assertThat(h.get("reason")).isEqualTo("LOW_CONFIDENCE"));
  }

  @Test
  void theConditionalUpdateChangesNothingWhenTheStatusIsNotTheExpectedOne() {
    assumeStatus("bytekart", "ORD-1051", "PLACED", null);

    int changed = orderActions.cancelIfStatus("bytekart", "ORD-1051", OrderStatus.PACKED, FixedClockConfig.NOW);

    assertThat(changed).isZero();
    assertThat(status("bytekart", "ORD-1051")).isEqualTo("PLACED");
    // greenleaf's ORD-1051 is DELIVERED; a tenant-blind update would cancel bytekart's PLACED ORD-1051.
    assertThat(orderActions.cancelIfStatus("greenleaf", "ORD-1051", OrderStatus.PLACED, FixedClockConfig.NOW))
        .as("identity is (tenant, order_id): greenleaf's ORD-1051 is not PLACED").isZero();
    assertThat(status("bytekart", "ORD-1051")).isEqualTo("PLACED");
  }
}
