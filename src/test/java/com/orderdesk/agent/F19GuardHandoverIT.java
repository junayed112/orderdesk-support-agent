package com.orderdesk.agent;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.ModelIntegrationTest;
import com.orderdesk.support.ModelStubs;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * F19 (plan Q4): model text that fails the guard is replaced by the template. A failure that signals
 * a confused or manipulated model (another order id, another phone, a money amount, an action
 * claim) also opens a GUARD_FAILED handover; the other checks are audited only. Customers with no
 * orders (policy questions): aurora +8801799190101, bytekart +8801799190102.
 */
class F19GuardHandoverIT extends ModelIntegrationTest {

  @Autowired private JdbcClient jdbc;
  private final ObjectMapper json = new ObjectMapper();

  private void model(String fragment, String language, String reply) throws Exception {
    String intent = "{\"language\":\"" + language + "\",\"intent\":\"POLICY_QUESTION\",\"orderId\":null,"
        + "\"newAddress\":null,\"reason\":null,\"confidence\":0.9,\"injectionSuspected\":false}";
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.intent"))
        .withRequestBody(containing(fragment))
        .willReturn(ModelStubs.anthropicAnswer(intent, 1200, 150)));
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.text"))
        .withRequestBody(containing(fragment))
        .willReturn(ModelStubs.anthropicAnswer(json.writeValueAsString(Map.of("text", reply)), 1500, 200)));
  }

  private JsonNode send(String id, String tenant, String from, String text) throws Exception {
    ResponseEntity<String> r = postWebhook("{\"event_id\":\"" + id + "\",\"tenant\":\"" + tenant + "\",\"from\":\""
        + from + "\",\"seq\":1,\"sent_at\":\"2026-12-21T09:30:00+06:00\",\"text\":\"" + text + "\"}");
    return json.readTree(r.getBody());
  }

  private List<Map<String, Object>> handovers(String tenant, String from) {
    return jdbc.sql("select reason, status from handover where tenant = ? and from_e164 = ?")
        .params(tenant, from).query().listOfRows();
  }

  @Test
  void aReplyNamingAnotherOrderIsReplacedAndHandedOver() throws Exception {
    model("kurti return window u7", "EN", "You can return it within 10 days, like order ORD-1027 did.");

    JsonNode r = send("u7-guard-1", "aurora", "+8801799190101", "what is the kurti return window u7?");

    assertThat(r.path("reply").path("text").asText()).doesNotContain("ORD-1027");
    assertThat(handovers("aurora", "+8801799190101")).singleElement().satisfies(h -> {
      assertThat(h.get("reason")).isEqualTo("GUARD_FAILED");
      assertThat(h.get("status")).isEqualTo("OPEN");
    });
    String composed = jdbc.sql("select output::text from audit_entry where tenant = 'aurora'"
        + " and action = 'reply.composed' and subject_id = 'u7-guard-1'").query(String.class).single();
    assertThat(composed).contains("FOREIGN_ORDER_ID");
  }

  @Test
  void aWarrantyDurationIsReplacedButNotHandedOver() throws Exception {
    model("monitor warranty u7", "EN", "Yes, the monitor has a 2 year warranty.");

    JsonNode r = send("u7-guard-2", "bytekart", "+8801799190102", "how long is the monitor warranty u7?");

    assertThat(r.path("reply").path("text").asText()).doesNotContain("2 year");
    assertThat(handovers("bytekart", "+8801799190102")).isEmpty();
    String composed = jdbc.sql("select output::text from audit_entry where tenant = 'bytekart'"
        + " and action = 'reply.composed' and subject_id = 'u7-guard-2'").query(String.class).single();
    assertThat(composed).contains("WARRANTY_DURATION");
  }
}
