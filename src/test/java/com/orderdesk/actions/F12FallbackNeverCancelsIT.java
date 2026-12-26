package com.orderdesk.actions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.support.ActionsIntegrationTest;
import org.junit.jupiter.api.Test;

/**
 * Q2 / U5-I3: when the model is down, the keyword rules decide, and they read "don't cancel" as
 * CANCEL. A fallback guess never changes an order: a person decides. Customer: bytekart ORD-1016
 * (+8801762992312).
 */
class F12FallbackNeverCancelsIT extends ActionsIntegrationTest {

  @Test
  void dontCancelMyOrderDecidedByTheRulesIsHandedOverAndNothingIsCancelled() {
    assumeStatus("bytekart", "ORD-1016", "PLACED", null);
    modelDown();

    JsonNode r = send("u5-fb-1016", "bytekart", "+8801762992312", 1, "please don't cancel my order ORD-1016");

    assertThat(r.path("decidedBy").asText()).isEqualTo("fallback:rules");
    action(r, "CANCEL", "ORD-1016", "HANDED_OVER");
    assertThat(status("bytekart", "ORD-1016")).isEqualTo("PLACED");
    assertThat(handovers("bytekart", "+8801762992312")).singleElement()
        .satisfies(h -> assertThat(h.get("reason")).isEqualTo("MODEL_DOWN"));
    assertThat(text(r)).contains("2");
  }
}
