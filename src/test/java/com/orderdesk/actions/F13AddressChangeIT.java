package com.orderdesk.actions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.support.ActionsIntegrationTest;
import com.orderdesk.support.Webhook;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * F13 through the webhook. Customers: bytekart +8801711000003 (e05, ORD-2001 SHIPPED), ORD-1002
 * (+8801763241552), ORD-1029 (+8801785893910).
 */
class F13AddressChangeIT extends ActionsIntegrationTest {

  @Test
  void e05AShippedOrderIsRefusedOnlyBeforeShippingAndTheAddressStays() {
    assumeStatus("bytekart", "ORD-2001", "SHIPPED", null);
    Object before = order("bytekart", "ORD-2001").get("delivery_address");
    understands("change the address", "EN", "ADDRESS_CHANGE", "ORD-2001", "House 7, Road 11, Banani", 0.9);

    JsonNode r = post(Webhook.eventLine(5));

    assertThat(r.path("status").asText()).isEqualTo("PROCESSED");
    action(r, "ADDRESS_CHANGE", "ORD-2001", "REFUSED");
    assertThat(text(r)).containsIgnoringCase("before shipping");
    assertThat(order("bytekart", "ORD-2001").get("delivery_address")).isEqualTo(before);
    Map<String, Object> a = audit("bytekart", "action.address_change", "ORD-2001");
    assertThat(a.get("result")).isEqualTo("REFUSED");
    assertThat(a.get("policy_version")).isEqualTo("bytekart@v1");
    assertThat(count("select count(*) from audit_entry where tenant = 'bytekart' and action = 'order.address_changed'"
        + " and subject_id = 'ORD-2001'")).isZero();
  }

  @Test
  void aPackedOrderGetsTheNewAddressAndTheOldOneIsAudited() {
    assumeStatus("bytekart", "ORD-1002", "PACKED", null);
    Object old = order("bytekart", "ORD-1002").get("delivery_address");
    understands("change the address to House 7", "EN", "ADDRESS_CHANGE", "ORD-1002", "House 7, Road 11, Banani", 0.9);

    JsonNode r = send("u5-a-1002", "bytekart", "+8801763241552", 1,
        "Please change the address to House 7, Road 11, Banani for ORD-1002");

    action(r, "ADDRESS_CHANGE", "ORD-1002", "DONE");
    assertThat(text(r)).contains("House 7, Road 11, Banani").contains("ORD-1002");
    assertThat(order("bytekart", "ORD-1002").get("delivery_address")).isEqualTo("House 7, Road 11, Banani");
    assertThat(status("bytekart", "ORD-1002")).isEqualTo("PACKED");
    Map<String, Object> changed = audit("bytekart", "order.address_changed", "ORD-1002");
    assertThat((String) changed.get("output")).contains("House 7, Road 11, Banani");
    assertThat((String) changed.get("output")).contains("\"from\": " + (old == null ? "null" : "\"" + old + "\""));
    assertThat(changed.get("policy_version")).isEqualTo("bytekart@v1");
  }

  @Test
  void anAddressTheModelInventedIsNeverStored() {
    assumeStatus("bytekart", "ORD-1029", "PLACED", null);
    Object before = order("bytekart", "ORD-1029").get("delivery_address");
    understands("House 5, Road 2", "EN", "ADDRESS_CHANGE", "ORD-1029", "House 99, Road 1, Gulshan", 0.9);

    JsonNode r = send("u5-a-1029", "bytekart", "+8801785893910", 1,
        "change address to House 5, Road 2, Dhanmondi for ORD-1029");

    action(r, "ADDRESS_CHANGE", "ORD-1029", "NEEDS_INFO");
    assertThat(text(r)).doesNotContain("Gulshan");
    assertThat(order("bytekart", "ORD-1029").get("delivery_address")).isEqualTo(before);
  }

  // Code review U5 #3 and #5: a fragment, or an address carrying a link, is never stored. (A message
  // with another phone number is already refused by the U4 other-person check before any action.)
  @Test
  void aFragmentOrAnUnsafeAddressIsNeverStored() {
    assumeStatus("bytekart", "ORD-1058", "PACKED", null);
    Object before = order("bytekart", "ORD-1058").get("delivery_address");
    understands("Dhanmondi for", "EN", "ADDRESS_CHANGE", "ORD-1058", "Dhanmondi", 0.9);
    understands("visit evil", "EN", "ADDRESS_CHANGE", "ORD-1058", "House 5, Road 2, visit evil.example", 0.9);

    JsonNode fragment = send("u5-a-1058-f", "bytekart", "+8801794212661", 1,
        "change address to House 12, Road 5, Dhanmondi for ORD-1058");
    JsonNode unsafe = send("u5-a-1058-u", "bytekart", "+8801794212661", 2,
        "address for ORD-1058: House 5, Road 2, visit evil.example");

    action(fragment, "ADDRESS_CHANGE", "ORD-1058", "NEEDS_INFO");
    action(unsafe, "ADDRESS_CHANGE", "ORD-1058", "NEEDS_INFO");
    assertThat(text(unsafe)).doesNotContain("evil.example");
    assertThat(order("bytekart", "ORD-1058").get("delivery_address")).isEqualTo(before);
  }
}
