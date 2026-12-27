package com.orderdesk.inbox;

import static com.orderdesk.support.Webhook.eventLine;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.orders.OrderRepository;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Plan cases 12, 13 and 15: the client's out-of-order and same-seq events, in file order. The fixed
 * clock gives every audit row the same time, so processing order is proven by each row's {@code
 * previousLastSeq} (e04 saw last_seq 2, so e05 ran first).
 */
@Import(ControllableEventHandler.Config.class)
class F06ConversationOrderIT extends IntegrationTest {

  @Autowired private JdbcClient jdbc;
  @Autowired private OrderRepository orders;

  private final ObjectMapper json = new ObjectMapper();

  @BeforeEach
  void reset() {
    ControllableEventHandler.reset();
  }

  private String arrival(String tenant, String eventId) {
    return jdbc.sql("select arrival from inbound_event where tenant = :t and event_id = :e")
        .param("t", tenant)
        .param("e", eventId)
        .query(String.class)
        .single();
  }

  private int lastSeq(String tenant, String phone) {
    return jdbc.sql("select last_seq from conversation where tenant = :t and from_e164 = :p")
        .param("t", tenant)
        .param("p", phone)
        .query(Integer.class)
        .single();
  }

  private JsonNode processedAudit(String tenant, String eventId) throws Exception {
    String inputs =
        jdbc.sql(
                "select inputs::text from audit_entry where tenant = :t and action = 'event.processed'"
                    + " and subject_type = 'EVENT' and subject_id = :e")
            .param("t", tenant)
            .param("e", eventId)
            .query(String.class)
            .single();
    return json.readTree(inputs);
  }

  @Test
  void eventsInFileOrder() throws Exception {
    // Lines 5 and 6: e05 (seq 2) arrives before e04 (seq 1).
    assertThat(json.readTree(postWebhook(eventLine(5)).getBody()).path("status").asText())
        .isEqualTo("PROCESSED");
    // U5 (U3 Q3): e05 already acted on ORD-2001, so the late e04 is SUPERSEDED and cancels nothing.
    JsonNode e04Reply = json.readTree(postWebhook(eventLine(6)).getBody());
    assertThat(e04Reply.path("status").asText()).isEqualTo("SUPERSEDED");
    assertThat(e04Reply.path("actions")).isEmpty();

    assertThat(arrival("bytekart", "e05")).isEqualTo("IN_ORDER");
    assertThat(arrival("bytekart", "e04")).isEqualTo("STALE");
    assertThat(lastSeq("bytekart", "+8801711000003")).isEqualTo(2);
    assertThat(orders.find("bytekart", "ORD-2001"))
        .get()
        .extracting(o -> o.status())
        .isEqualTo(OrderStatus.SHIPPED);

    JsonNode e05 = processedAudit("bytekart", "e05");
    JsonNode e04 = processedAudit("bytekart", "e04");
    assertThat(e05.path("arrival").asText()).isEqualTo("IN_ORDER");
    assertThat(e05.path("previousLastSeq").asInt()).isZero();
    assertThat(e04.path("arrival").asText()).isEqualTo("STALE");
    assertThat(e04.path("previousLastSeq").asInt()).as("e05 was processed first").isEqualTo(2);
    assertThat(e04.path("eventIds").get(0).asText()).isEqualTo("e04");

    // Case 15: the handler is told a stale event may not change state.
    assertThat(ControllableEventHandler.CONTEXTS.get("bytekart/e05").mayChangeState()).isTrue();
    assertThat(ControllableEventHandler.CONTEXTS.get("bytekart/e04").mayChangeState()).isFalse();
    assertThat(ControllableEventHandler.CONTEXTS.get("bytekart/e04").previousLastSeq())
        .isEqualTo(2);

    // Lines 8 and 10: e07 and e09, both seq 1 in greenleaf/+8801711000001 (Q2: equal is stale).
    // e07 may already have been processed by F07WebhookScopeIT, so it is PROCESSED or DUPLICATE.
    assertThat(json.readTree(postWebhook(eventLine(8)).getBody()).path("status").asText())
        .isIn("PROCESSED", "DUPLICATE");
    assertThat(json.readTree(postWebhook(eventLine(10)).getBody()).path("status").asText())
        .isEqualTo("PROCESSED");
    assertThat(arrival("greenleaf", "e07")).isEqualTo("IN_ORDER");
    assertThat(arrival("greenleaf", "e09")).isEqualTo("STALE");
    assertThat(lastSeq("greenleaf", "+8801711000001")).isEqualTo(1);

    // Line 11: e10 (seq 3) after e05 and e04.
    postWebhook(eventLine(11));
    assertThat(arrival("bytekart", "e10")).isEqualTo("IN_ORDER");
    assertThat(lastSeq("bytekart", "+8801711000003")).isEqualTo(3);
  }
}
