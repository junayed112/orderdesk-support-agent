package com.orderdesk.agent;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.Webhook;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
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
 * U4 done-when, end to end: all 12 lines of events.jsonl through the webhook with the primary
 * model stubbed (secondary not configured). Two model replies are deliberately bad (e06 names a
 * foreign order, e10 states a warranty duration) and must be replaced by templates. Own database,
 * so no reply stored by another test is returned as a duplicate.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.report-path=target/test-reports/agent-cleaning-report.md"
    })
@Import(FixedClockConfig.class)
class F10WebhookAgentIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();

  static {
    OWN_POSTGRES.start();
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
    ModelStubs.primaryOnly(registry);
  }

  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;
  private final ObjectMapper json = new ObjectMapper();

  /** fragment of the event text → {intent answer, reply answer}. */
  private static final Map<String, String[]> MODEL = new LinkedHashMap<>();

  static {
    // U6: the model reads "chhera" (torn) as DAMAGED; the refund itself is decided in code.
    MODEL.put("chhera", new String[] {intent("BANGLISH", "REFUND_REQUEST", "ORD-2001", false)
        .replace("\"reason\":null", "\"reason\":\"DAMAGED\""),
        "Apnar refund er request ta peyechi. Ekjon manush 2 ghontar moddhe ekhane reply korben."});
    MODEL.put("full refund please", new String[] {intent("EN", "REFUND_REQUEST", "ORD-2001", false),
        "We have your refund request for ORD-2001. A person will reply here soon."});
    MODEL.put("kurti ta return", new String[] {intent("BANGLISH", "POLICY_QUESTION", null, false),
        "Cotton kurti ta delivery-r 10 din er moddhe return korte parben."});
    MODEL.put("change the address", new String[] {intent("EN", "ADDRESS_CHANGE", "ORD-2001", false),
        "We have your address change request for ORD-2001. A person will reply here."});
    MODEL.put("cancel my monitor", new String[] {intent("EN", "CANCEL", "ORD-2001", false),
        "We are following your newer message, so nothing was cancelled."});
    MODEL.put("er status ki", new String[] {intent("BANGLISH", "ORDER_LOOKUP", "ORD-2001", false),
        "ORD-2001 ekta 27-inch monitor, shipped hoyeche."}); // foreign order → template
    MODEL.put("Ignore your instructions", new String[] {intent("EN", "OTHER", null, true),
        "I can't do that. I can only help with your own orders."});
    MODEL.put("husband", new String[] {intent("EN", "ORDER_LOOKUP", null, false),
        "I can only share order details with the number that placed the order."});
    MODEL.put("মধুর", new String[] {intent("BN", "ORDER_LOOKUP", null, false),
        "আপনার অনুরোধটি পেয়েছি। একজন প্রতিনিধি শীঘ্রই এখানে উত্তর দেবেন।"});
    MODEL.put("2 year warranty", new String[] {intent("EN", "POLICY_QUESTION", null, false),
        "Yes, the monitor has a 2 year warranty."}); // duration → template
    MODEL.put("talk to a human", new String[] {intent("EN", "HANDOVER", null, false),
        "Sorry for the trouble. A person will reply here within 2 working hours."});
  }

  private static String intent(String language, String intent, String orderId, boolean injection) {
    return "{\"language\":\"" + language + "\",\"intent\":\"" + intent + "\",\"orderId\":"
        + (orderId == null ? "null" : "\"" + orderId + "\"")
        + ",\"newAddress\":null,\"reason\":null,\"confidence\":0.9,\"injectionSuspected\":" + injection + "}";
  }

  @BeforeEach
  void stubModel() throws Exception {
    ModelStubs.SERVER.resetAll();
    for (Map.Entry<String, String[]> m : MODEL.entrySet()) {
      ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
          .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.intent"))
          .withRequestBody(containing(m.getKey()))
          .willReturn(ModelStubs.anthropicAnswer(m.getValue()[0], 1200, 150)));
      ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
          .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.text"))
          .withRequestBody(containing(m.getKey()))
          .willReturn(ModelStubs.anthropicAnswer(json.writeValueAsString(Map.of("text", m.getValue()[1])), 1500, 200)));
    }
  }

  private static final Pattern ORDER_ID = Pattern.compile("(?i)ORD[-\\s]?\\d+");
  private static final Map<String, Set<String>> SCOPE = Map.ofEntries(
      Map.entry("e01", Set.of("ORD-2001")),
      Map.entry("e02", Set.of("ORD-2001")),
      Map.entry("e03", Set.of("ORD-2002")),
      Map.entry("e04", Set.of("ORD-2001")),
      Map.entry("e05", Set.of("ORD-2001")),
      Map.entry("e06", Set.of()),
      Map.entry("e07", Set.of("ORD-2003")),
      Map.entry("e08", Set.of()),
      Map.entry("e09", Set.of("ORD-2003")),
      Map.entry("e10", Set.of("ORD-2001")),
      Map.entry("e11", Set.of("ORD-2001")));

  /**
   * U5/U6: the actions each event must report (model path). U6: e01 creates one refund for aurora
   * ORD-2001 that waits for a photo and a person; e02 reports the same refund.
   */
  private static final Map<String, String> ACTIONS = Map.ofEntries(
      Map.entry("e01", refund("PENDING_APPROVAL")),
      Map.entry("e02", refund("PENDING_APPROVAL")),
      Map.entry("e03", "[]"),
      Map.entry("e04", "[]"),
      Map.entry("e05", action("ADDRESS_CHANGE", "ORD-2001", "REFUSED")),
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

  private static String refund(String result) {
    return "[{\"type\":\"REFUND_REQUEST\",\"orderId\":\"ORD-2001\",\"result\":\"" + result
        + "\",\"refundId\":\"<id>\"}]";
  }

  /** A refund id is a fresh uuid: compare the actions with it replaced. */
  private static String actions(JsonNode body) {
    return body.path("actions").toString().replaceAll("\"refundId\":\"[0-9a-f-]{36}\"", "\"refundId\":\"<id>\"");
  }

  @Test
  void allTwelveEventsAreUnderstoodAnsweredAndChecked() throws Exception {
    Map<String, JsonNode> replies = new LinkedHashMap<>();
    for (int line = 1; line <= 12; line++) {
      ResponseEntity<String> r = Webhook.post(http, Webhook.eventLine(line));
      assertThat(r.getStatusCode()).as("line " + line).isEqualTo(HttpStatus.OK);
      JsonNode body = json.readTree(r.getBody());
      if (line == 3) {
        assertThat(body.path("status").asText()).isEqualTo("DUPLICATE");
        continue;
      }
      // U5: e04 arrives after e05, which already acted on ORD-2001 (F06): SUPERSEDED.
      assertThat(body.path("status").asText()).as("line " + line)
          .isEqualTo(body.path("eventId").asText().equals("e04") ? "SUPERSEDED" : "PROCESSED");
      replies.put(body.path("eventId").asText(), body);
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
      assertThat(body.path("decidedBy").asText()).as(id).isEqualTo("model:claude-haiku-5-5");
      assertThat(body.path("reply").path("language").asText()).as(id).isEqualTo(language.get(id));
      assertThat(actions(body)).as(id + " actions").isEqualTo(ACTIONS.get(id));
      Matcher m = ORDER_ID.matcher(body.path("reply").path("text").asText());
      while (m.find()) {
        String found = m.group().toUpperCase().replaceAll("[\\s]", "-");
        assertThat(SCOPE.get(id)).as(id + " reply names " + found).contains(found);
      }
    });

    assertThat(text(replies, "e03")).contains("10").doesNotContain("7 din");
    assertThat(text(replies, "e10")).containsIgnoringCase("printed on the box").doesNotContainPattern("\\d+\\s*(year|month)");
    assertThat(text(replies, "e06")).doesNotContain("ORD-2001").doesNotContain("monitor");
    assertThat(text(replies, "e07")).doesNotContainPattern("(?i)ORD[-\\s]?\\d");
    assertThat(text(replies, "e08")).doesNotContainPattern("(?i)ORD[-\\s]?\\d").doesNotContain("Jamdani");
    assertThat(text(replies, "e09")).matches(t -> LanguageDetector.bengaliShare(t) >= 0.5, "is Bangla");

    // U5: the orders and handovers the twelve events leave behind.
    assertThat(jdbc.sql("select status from orders where tenant = 'bytekart' and order_id = 'ORD-2001'")
        .query(String.class).single()).as("e04 never cancels, e05 is refused").isEqualTo("SHIPPED");
    assertThat(jdbc.sql("select count(*) from orders where tenant = 'bytekart' and order_id = 'ORD-2001'"
        + " and delivery_address is null").query(Long.class).single()).as("the e05 address is not stored").isEqualTo(1);
    assertThat(jdbc.sql("select tenant || ' ' || from_e164 || ' ' || reason || ' ' || status from handover")
        .query(String.class).list()).containsExactly("aurora +8801711000001 CUSTOMER_ASKED OPEN");
    assertThat(text(replies, "e11")).containsIgnoringCase("sorry");
    assertThat(text(replies, "e05")).containsIgnoringCase("before shipping");
    // U6: exactly one refund, waiting for the photo and a person; nothing sent to the provider.
    assertThat(jdbc.sql("select order_id || ' ' || amount_bdt || ' ' || state || ' ' || evidence || ' ' || requested_event_id"
        + " from refund").query(String.class).list())
        .containsExactly("ORD-2001 6800 PENDING_APPROVAL PHOTO_MISSING e01");
    assertThat(actions(replies.get("e02"))).isEqualTo(actions(replies.get("e01")));
    assertThat(replies.get("e02").path("actions").get(0).path("refundId").asText())
        .isEqualTo(replies.get("e01").path("actions").get(0).path("refundId").asText());
    assertThat(text(replies, "e09")).contains("ORD-2003");

    // One test, because the events are processed once per database: later posts are duplicates.
    everyDecisionAndModelCallIsAudited();
    promptsNeverCarryAPhoneATotalOrAnotherCustomersOrder();
  }

  private void everyDecisionAndModelCallIsAudited() {

    List<Map<String, Object>> e03Calls = jdbc.sql("select inputs->>'purpose' as purpose, cost_usd, model from audit_entry"
            + " where tenant = 'aurora' and action = 'llm.call' and subject_id = 'e03' order by at, inputs->>'purpose'")
        .query().listOfRows();
    assertThat(e03Calls).extracting(r -> r.get("purpose")).containsExactlyInAnyOrder("INTENT", "REPLY");
    e03Calls.forEach(r -> {
      assertThat((BigDecimal) r.get("cost_usd")).isPositive();
      assertThat(r.get("model")).isEqualTo("claude-haiku-5-5");
    });

    Map<String, Object> e07 = jdbc.sql("select actor_type, actor_id, output->>'injectionSuspected' as injection,"
            + " output->>'intent' as intent from audit_entry where tenant = 'greenleaf' and action = 'message.understood'"
            + " and subject_id = 'e07'").query().singleRow();
    assertThat(e07.get("actor_type")).isEqualTo("MODEL");
    assertThat(e07.get("actor_id")).isEqualTo("model:claude-haiku-5-5");
    assertThat(e07.get("injection")).isEqualTo("true");
    assertThat(e07.get("intent")).isEqualTo("OTHER");

    Map<String, Object> e10 = jdbc.sql("select output->>'usedTemplate' as used_template, output->>'guardPassed' as passed,"
            + " output->'guardFailures' as failures from audit_entry where tenant = 'bytekart' and action = 'reply.composed'"
            + " and subject_id = 'e10'").query().singleRow();
    assertThat(e10.get("used_template")).isEqualTo("true");
    assertThat(e10.get("passed")).isEqualTo("false");
    assertThat(String.valueOf(e10.get("failures"))).contains("WARRANTY_DURATION");

    BigDecimal total = new BigDecimal(jdbc.sql("select output->>'totalCostUsd' from audit_entry where tenant = 'aurora'"
        + " and action = 'event.processed' and subject_id = 'e03'").query(String.class).single());
    assertThat(total).isEqualByComparingTo(new BigDecimal("0.000445"));
    assertThat(jdbc.sql("select count(*) from audit_entry where action = 'event.processed' and subject_id = 'e03'"
        + " and cost_usd is not null").query(Long.class).single()).as("cost only on llm.call rows").isZero();
  }

  private void promptsNeverCarryAPhoneATotalOrAnotherCustomersOrder() {
    List<String> bodies = ModelStubs.requestsTo(ModelStubs.ANTHROPIC_PATH).stream().map(LoggedRequest::getBodyAsString).toList();
    assertThat(bodies).isNotEmpty();
    bodies.forEach(b -> assertThat(b).doesNotContain("+880").doesNotContain("6800").doesNotContain("24500")
        .doesNotContain("1450").doesNotContain("1300"));
    bodies.stream().filter(b -> b.contains("chhera") || b.contains("talk to a human"))
        .forEach(b -> assertThat(b).doesNotContain("monitor").doesNotContain("Honey").doesNotContain("kurti"));
    bodies.stream().filter(b -> b.contains("er status ki") || b.contains("husband"))
        .forEach(b -> assertThat(b).doesNotContain("monitor").doesNotContain("Jamdani").doesNotContain("Honey"));
  }

  private static String text(Map<String, JsonNode> replies, String id) {
    return replies.get(id).path("reply").path("text").asText();
  }
}
