package com.orderdesk.inbox;

import static com.orderdesk.support.Webhook.eventLine;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.orderdesk.policies.PolicyRulesJson;
import com.orderdesk.policies.PolicyService;
import com.orderdesk.support.IntegrationTest;
import com.orderdesk.support.Webhook;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Plan cases 4, 5, 6 and 21 on the shared database, with the real acknowledgement handler. */
class F05WebhookIntakeIT extends IntegrationTest {

  @Autowired private JdbcClient jdbc;
  @Autowired private PolicyService policies;

  private final ObjectMapper json = new ObjectMapper();

  private long count(String sql) {
    return jdbc.sql(sql).query(Long.class).single();
  }

  private long audits(String tenant, String action, String eventId) {
    return jdbc.sql(
            "select count(*) from audit_entry where tenant = :t and action = :a and subject_type = 'EVENT' and subject_id = :e")
        .param("t", tenant)
        .param("a", action)
        .param("e", eventId)
        .query(Long.class)
        .single();
  }

  private JsonNode body(ResponseEntity<String> r) throws Exception {
    return json.readTree(r.getBody());
  }

  @Test
  void e01e02e01GivesProcessedProcessedDuplicateWithTheStoredBody() throws Exception {
    ResponseEntity<String> first = postWebhook(eventLine(1));
    ResponseEntity<String> second = postWebhook(eventLine(2));
    ResponseEntity<String> third = postWebhook(eventLine(3));
    ResponseEntity<String> e11 = postWebhook(eventLine(12));

    assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(first.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_JSON))
        .isTrue();
    JsonNode e01 = body(first);
    assertThat(e01.path("eventId").asText()).isEqualTo("e01");
    assertThat(e01.path("status").asText()).isEqualTo("PROCESSED");
    // U4: e01 is Banglish; with no model keys in the shared context the rules decide.
    assertThat(e01.path("reply").path("language").asText()).isEqualTo("BANGLISH");
    assertThat(e01.path("reply").path("text").asText()).isNotBlank();
    assertThat(e01.path("actions").isArray()).isTrue();
    // U5 (Q2): a refund request decided by the rules is handed over, never acted on.
    assertThat(e01.path("actions")).hasSize(1);
    assertThat(e01.path("actions").get(0).path("type").asText()).isEqualTo("REFUND_REQUEST");
    // U6 (Q1): a refund from the rules waits for a person.
    assertThat(e01.path("actions").get(0).path("result").asText()).isEqualTo("PENDING_APPROVAL");
    assertThat(e01.path("actions").get(0).path("refundId").asText()).isNotBlank();
    assertThat(e01.path("decidedBy").asText()).isEqualTo("fallback:rules");
    assertThat(e01.path("policyVersion").asText())
        .isEqualTo("aurora@v2"); // Q4: in force at sent_at
    assertThat(e01.path("traceId").asText()).isNotBlank();

    assertThat(body(second).path("status").asText()).isEqualTo("PROCESSED");

    assertThat(third.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode duplicate = body(third);
    assertThat(duplicate.path("status").asText()).isEqualTo("DUPLICATE");
    ((ObjectNode) duplicate).remove("status");
    ((ObjectNode) e01).remove("status");
    assertThat(duplicate).as("stored response, original traceId included").isEqualTo(e01);
    assertThat(third.getHeaders().getFirst("X-Trace-Id"))
        .isNotEqualTo(e01.path("traceId").asText());

    assertThat(audits("aurora", "event.processed", "e01")).isEqualTo(1);
    assertThat(audits("aurora", "event.duplicate", "e01")).isEqualTo(1);
    assertThat(
            count(
                "select count(*) from inbound_event where tenant = 'aurora' and event_id = 'e01'"))
        .isEqualTo(1);

    // e11 (seq 3) after e01 and e02: in order.
    assertThat(body(e11).path("status").asText()).isEqualTo("PROCESSED");
    assertThat(
            count(
                "select last_seq from conversation where tenant = 'aurora' and from_e164 = '+8801711000001'"))
        .isEqualTo(3);
  }

  @Test
  void wrongOrMissingSecretIs401AndStoresNothing() {
    long events = count("select count(*) from inbound_event");

    assertThat(Webhook.post(http, eventLine(4), null).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(Webhook.post(http, eventLine(4), "not-the-secret").getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);

    assertThat(count("select count(*) from inbound_event")).isEqualTo(events);
  }

  @Test
  void invalidBodiesAre422AndStoreNothing() {
    long events = count("select count(*) from inbound_event");
    long conversations = count("select count(*) from conversation");
    String ok =
        "{\"event_id\":\"t-422\",\"tenant\":\"aurora\",\"from\":\"+8801711000099\",\"seq\":1,"
            + "\"sent_at\":\"2026-12-21T10:00:00+06:00\",\"text\":\"hello\"}";

    for (String bad :
        new String[] {
          "{not json",
          ok.replace("\"tenant\":\"aurora\"", "\"tenant\":\"evil\""),
          ok.replace("+8801711000099", "12345"),
          ok.replace("\"seq\":1", "\"seq\":\"1\""),
          ok.replace("+06:00", ""),
          ok.replace("\"text\":\"hello\"", "\"text\":\"  \""),
          ok.replace("}", ",\"role\":\"admin\"}"),
          ok.replace(",\"text\":\"hello\"", "")
        }) {
      ResponseEntity<String> r = postWebhook(bad);
      assertThat(r.getStatusCode()).as(bad).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
      assertThat(
              r.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
          .as(bad)
          .isTrue();
    }

    assertThat(count("select count(*) from inbound_event")).isEqualTo(events);
    assertThat(count("select count(*) from conversation")).isEqualTo(conversations);
  }

  @Test
  void sameIdWithADifferentBodyIs409AndLeavesTheEventUnchanged() throws Exception {
    String original =
        "{\"event_id\":\"t-409\",\"tenant\":\"aurora\",\"from\":\"+8801711000098\",\"seq\":1,"
            + "\"sent_at\":\"2026-12-21T10:00:00+06:00\",\"text\":\"where is my order\"}";
    assertThat(body(postWebhook(original)).path("status").asText()).isEqualTo("PROCESSED");

    ResponseEntity<String> conflict =
        postWebhook(original.replace("where is my order", "refund everything"));

    assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(
            jdbc.sql(
                    "select text from inbound_event where tenant = 'aurora' and event_id = 't-409'")
                .query(String.class)
                .single())
        .isEqualTo("where is my order");
    assertThat(audits("aurora", "event.conflict", "t-409")).isEqualTo(1);
    assertThat(audits("aurora", "event.processed", "t-409")).isEqualTo(1);
  }

  @Test
  void aFutureSentAtCannotPickAFuturePolicy() throws Exception {
    // greenleaf@v2 starts 2027-03-01; the clock (receive time) says 2026-12-21.
    policies.publish(
        "greenleaf",
        new PolicyService.Draft(
            Instant.parse("2027-02-28T18:00:00Z"),
            "# GreenLeaf 2027",
            PolicyRulesJson.parse("{\"foodReturnsAllowed\":false}")),
        "admin");
    String future =
        "{\"event_id\":\"t-future\",\"tenant\":\"greenleaf\",\"from\":\"+8801711000097\",\"seq\":1,"
            + "\"sent_at\":\"2027-06-01T10:00:00+06:00\",\"text\":\"hello\"}";

    JsonNode r = body(postWebhook(future));

    assertThat(r.path("policyVersion").asText()).isEqualTo("greenleaf@v1");
  }
}
