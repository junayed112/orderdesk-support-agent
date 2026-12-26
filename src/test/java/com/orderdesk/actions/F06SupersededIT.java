package com.orderdesk.actions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.support.ActionsIntegrationTest;
import org.junit.jupiter.api.Test;

/**
 * F06, finished in U5: a late state-changing request never runs. It is SUPERSEDED when a later
 * event already acted on the same order (Q8), otherwise handed over (LATE_MESSAGE). Customers:
 * bytekart ORD-1011 (+8801739962626), greenleaf ORD-1006 (+8801788248519). The e04/e05 pair itself
 * runs in the all-events webhook tests.
 */
class F06SupersededIT extends ActionsIntegrationTest {

  @Test
  void aLateCancelAfterAnAddressChangeOnTheSameOrderIsSuperseded() {
    assumeStatus("bytekart", "ORD-1011", "PLACED", null);
    understands("address to House 1", "EN", "ADDRESS_CHANGE", "ORD-1011", "House 1, Road 2, Uttara", 0.9);
    understands("cancel ORD-1011", "EN", "CANCEL", "ORD-1011");

    JsonNode newer = send("u5-s-new", "bytekart", "+8801739962626", 2,
        "don't cancel, change the address to House 1, Road 2, Uttara for ORD-1011");
    JsonNode late = send("u5-s-old", "bytekart", "+8801739962626", 1, "cancel ORD-1011");

    action(newer, "ADDRESS_CHANGE", "ORD-1011", "DONE");
    assertThat(late.path("status").asText()).isEqualTo("SUPERSEDED");
    assertThat(late.path("actions")).isEmpty();
    assertThat(status("bytekart", "ORD-1011")).isEqualTo("PLACED");
    assertThat(handovers("bytekart", "+8801739962626")).isEmpty();
    assertThat(jdbc.sql("select outcome from inbound_event where tenant = 'bytekart' and event_id = 'u5-s-old'")
        .query(String.class).single()).isEqualTo("SUPERSEDED");
  }

  @Test
  void aLateCancelWithNothingNewerOnTheOrderIsHandedOver() {
    assumeStatus("greenleaf", "ORD-1006", "SHIPPED", null);
    understands("where is ORD-1006", "EN", "ORDER_LOOKUP", "ORD-1006");
    understands("cancel ORD-1006", "EN", "CANCEL", "ORD-1006");

    JsonNode newer = send("u5-l-new", "greenleaf", "+8801788248519", 2, "where is ORD-1006?");
    JsonNode late = send("u5-l-old", "greenleaf", "+8801788248519", 1, "cancel ORD-1006");

    action(newer, "LOOKUP", "ORD-1006", "DONE");
    assertThat(late.path("status").asText()).isEqualTo("PROCESSED");
    assertThat(late.path("actions")).hasSize(1);
    assertThat(late.path("actions").get(0).path("type").asText()).isEqualTo("HANDOVER");
    assertThat(late.path("actions").get(0).path("result").asText()).isEqualTo("HANDED_OVER");
    assertThat(status("greenleaf", "ORD-1006")).isEqualTo("SHIPPED");
    assertThat(handovers("greenleaf", "+8801788248519")).singleElement()
        .satisfies(h -> assertThat(h.get("reason")).isEqualTo("LATE_MESSAGE"));
  }

  // Code review U5 #6: a late cancel from a number with no orders is answered, not handed over.
  @Test
  void aLateCancelFromANumberWithNoOrdersGetsNoOrdersNotAHandover() {
    String phone = "+8801799000777";
    understands("return policy please", "EN", "POLICY_QUESTION", null);
    understands("cancel my order please", "EN", "CANCEL", null);

    send("u5-n-new", "bytekart", phone, 2, "return policy please");
    JsonNode late = send("u5-n-old", "bytekart", phone, 1, "cancel my order please");

    assertThat(late.path("status").asText()).isEqualTo("PROCESSED");
    assertThat(late.path("actions")).isEmpty();
    assertThat(jdbc.sql("select decision->'result'->'facts'->>'kind' from inbound_event"
            + " where tenant = 'bytekart' and event_id = 'u5-n-old'")
        .query(String.class).single()).isEqualTo("NO_ORDERS_ON_NUMBER");
    assertThat(handovers("bytekart", phone)).isEmpty();
  }
}
