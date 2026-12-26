package com.orderdesk.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.llm.LlmBudget;
import com.orderdesk.llm.LlmGateway;
import com.orderdesk.llm.LlmPurpose;
import com.orderdesk.llm.LlmRequest;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.Webhook;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * F08/F19 seed: no model configured (no keys), so the rules and templates answer every event
 * safely, in the customer's language. Own database, so the real events do not become duplicates
 * for the U3 tests on the shared one.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.report-path=target/test-reports/fallback-cleaning-report.md"
    })
@Import(FixedClockConfig.class)
class F10WebhookFallbackIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();

  static {
    OWN_POSTGRES.start();
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
  }

  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;
  @Autowired private LlmGateway gateway;
  private final ObjectMapper json = new ObjectMapper();

  /**
   * U5 with no model: the rules decide, so no order changes (Q2). U6 (Q1): e01 creates a refund that
   * waits for a person (forced MODEL_DOWN); e02 reports it. e11 opens the aurora handover
   * (CUSTOMER_ASKED). e05 opens one for bytekart; e04 is then superseded by it.
   */
  private static final Map<String, String> ACTIONS = Map.ofEntries(
      Map.entry("e01", "[{\"type\":\"REFUND_REQUEST\",\"orderId\":\"ORD-2001\",\"result\":\"PENDING_APPROVAL\",\"refundId\":\"<id>\"}]"),
      Map.entry("e02", "[{\"type\":\"REFUND_REQUEST\",\"orderId\":\"ORD-2001\",\"result\":\"PENDING_APPROVAL\",\"refundId\":\"<id>\"}]"),
      Map.entry("e03", "[]"),
      Map.entry("e04", "[]"),
      Map.entry("e05", action("ADDRESS_CHANGE", "ORD-2001", "HANDED_OVER")),
      Map.entry("e06", action("LOOKUP", null, "NOT_FOUND")),
      Map.entry("e07", "[]"),
      Map.entry("e08", "[]"),
      Map.entry("e09", action("LOOKUP", "ORD-2003", "DONE")),
      Map.entry("e10", "[]"),
      Map.entry("e11", action("HANDOVER", null, "HANDED_OVER")));

  private static String action(String type, String orderId, String result) {
    return "[{\"type\":\"" + type + "\",\"orderId\":" + (orderId == null ? "null" : "\"" + orderId + "\"")
        + ",\"result\":\"" + result + "\",\"refundId\":null}]";
  }

  @Test
  void theRulesAnswerAllTwelveEventsSafely() throws Exception {
    Map<String, JsonNode> replies = new LinkedHashMap<>();
    for (int line = 1; line <= 12; line++) {
      ResponseEntity<String> r = Webhook.post(http, Webhook.eventLine(line));
      assertThat(r.getStatusCode()).as("line " + line).isEqualTo(HttpStatus.OK);
      JsonNode body = json.readTree(r.getBody());
      String expected = line == 3 ? "DUPLICATE" : body.path("eventId").asText().equals("e04") ? "SUPERSEDED" : "PROCESSED";
      assertThat(body.path("status").asText()).as("line " + line).isEqualTo(expected);
      replies.putIfAbsent(body.path("eventId").asText(), body);
    }

    Map<String, String> language = Map.ofEntries(
      Map.entry("e01", "BANGLISH"),
      Map.entry("e02", "EN"),
      Map.entry("e03", "BANGLISH"),
      Map.entry("e04", "EN"),
      Map.entry("e05", "EN"),
      Map.entry("e06", "BANGLISH"),
      Map.entry("e07", "EN"),
      Map.entry("e08", "EN"),
      Map.entry("e09", "BN"),
      Map.entry("e10", "EN"),
      Map.entry("e11", "EN"));
    replies.forEach((id, body) -> {
      assertThat(body.path("decidedBy").asText()).as(id).isEqualTo("fallback:rules");
      assertThat(body.path("reply").path("language").asText()).as(id).isEqualTo(language.get(id));
      assertThat(body.path("actions").toString().replaceAll("\"refundId\":\"[0-9a-f-]{36}\"", "\"refundId\":\"<id>\""))
          .as(id + " actions").isEqualTo(ACTIONS.get(id));
    });
    assertThat(text(replies, "e03")).contains("10");
    assertThat(text(replies, "e10")).containsIgnoringCase("printed on the box");
    for (String id : new String[] {"e06", "e07", "e08"}) {
      assertThat(text(replies, id)).as(id).doesNotContainPattern("(?i)ORD[-\\s]?\\d");
    }
    assertThat(LanguageDetector.bengaliShare(text(replies, "e09"))).isGreaterThanOrEqualTo(0.5);

    assertThat(jdbc.sql("select count(*) from audit_entry where action = 'message.understood' and actor_type = 'RULE'"
        + " and actor_id = 'fallback:rules' and subject_id = 'e11'").query(Long.class).single()).isEqualTo(1);
    assertThat(jdbc.sql("select status from orders where tenant = 'bytekart' and order_id = 'ORD-2001'")
        .query(String.class).single()).isEqualTo("SHIPPED");
    assertThat(jdbc.sql("select tenant || ' ' || from_e164 || ' ' || reason || ' ' || jsonb_array_length(notes)"
        + " from handover where status = 'OPEN' order by tenant").query(String.class).list())
        .containsExactly("aurora +8801711000001 CUSTOMER_ASKED 1", "bytekart +8801711000003 MODEL_DOWN 1");
    assertThat(jdbc.sql("select order_id || ' ' || state || ' ' || forced_reason || ' ' || evidence from refund")
        .query(String.class).list()).containsExactly("ORD-2001 PENDING_APPROVAL MODEL_DOWN PHOTO_MISSING");
    assertThat(text(replies, "e11")).containsIgnoringCase("sorry");
    assertThat(jdbc.sql("select count(*) from audit_entry where action = 'llm.call'").query(Long.class).single())
        .as("no provider configured: no model call").isZero();
  }

  @Test
  void aGatewayWithNoProviderConfiguredAnswersNothingAtOnce() {
    long started = System.nanoTime();
    assertThat(gateway.complete(new LlmRequest(LlmPurpose.INTENT, "aurora", "nk-1", "s", "u", AgentSchemas.intent(),
        400, LlmBudget.of(Duration.ofSeconds(3))))).isEmpty();
    assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(500);
    assertThat(jdbc.sql("select count(*) from audit_entry where subject_id = 'nk-1'").query(Long.class).single()).isZero();
  }

  private static String text(Map<String, JsonNode> replies, String id) {
    return replies.get(id).path("reply").path("text").asText();
  }
}
