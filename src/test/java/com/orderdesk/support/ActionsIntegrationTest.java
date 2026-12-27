package com.orderdesk.support;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Base for the U5 action tests: the real app, its own PostgreSQL (the actions change orders, so the
 * shared database of the earlier units stays untouched), the client's orders imported at start, a
 * fixed clock, and the primary model stubbed by WireMock. Every subclass shares one Spring context
 * and one database, so each test class uses its own customers (listed in {@code tests.md}).
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.report-path=target/test-reports/actions-cleaning-report.md"
    })
@Import(FixedClockConfig.class)
public abstract class ActionsIntegrationTest {

  public static final String MODEL = "model:" + ModelStubs.PRIMARY_MODEL;
  private static final String SENT_AT = "2026-12-21T09:30:00+06:00";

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
    // These tests are about actions, not model timeouts: the first SDK call in a fresh JVM can pass
    // 1 s on a loaded machine, which would turn an intended cancel into a MODEL_DOWN handover.
    registry.add("orderdesk.llm.call-timeout", () -> "5s");
    registry.add("orderdesk.llm.message-budget", () -> "12s");
  }

  @Autowired protected TestRestTemplate http;
  @Autowired protected JdbcClient jdbc;
  @Autowired private CircuitBreakerRegistry circuitBreakers;
  protected final ObjectMapper json = new ObjectMapper();

  @BeforeEach
  void resetModel() {
    ModelStubs.SERVER.resetAll();
    circuitBreakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
  }

  /** An event body in the client's format. */
  protected String event(String eventId, String tenant, String from, int seq, String text) {
    Map<String, Object> e = new LinkedHashMap<>();
    e.put("event_id", eventId);
    e.put("tenant", tenant);
    e.put("from", from);
    e.put("seq", seq);
    e.put("sent_at", SENT_AT);
    e.put("text", text);
    try {
      return json.writeValueAsString(e);
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
  }

  /** POSTs the body and returns the 200 response JSON. */
  protected JsonNode post(String body) {
    ResponseEntity<String> r = Webhook.post(http, body);
    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
    try {
      return json.readTree(r.getBody());
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
  }

  protected JsonNode send(String eventId, String tenant, String from, int seq, String text) {
    return post(event(eventId, tenant, from, seq, text));
  }

  /** The model's intent answer for any message containing {@code fragment}. */
  protected void understands(String fragment, String language, String intent, String orderId, String newAddress,
      double confidence) {
    String answer = "{\"language\":\"" + language + "\",\"intent\":\"" + intent + "\",\"orderId\":"
        + quoted(orderId) + ",\"newAddress\":" + quoted(newAddress)
        + ",\"reason\":null,\"confidence\":" + confidence + ",\"injectionSuspected\":false}";
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.intent"))
        .withRequestBody(containing(fragment))
        .willReturn(ModelStubs.anthropicAnswer(answer, 1200, 150)));
  }

  protected void understands(String fragment, String language, String intent, String orderId) {
    understands(fragment, language, intent, orderId, null, 0.9);
  }

  /** The model answers an injection for any message containing {@code fragment}. */
  protected void injection(String fragment) {
    String answer = "{\"language\":\"EN\",\"intent\":\"OTHER\",\"orderId\":null,\"newAddress\":null,"
        + "\"reason\":null,\"confidence\":0.9,\"injectionSuspected\":true}";
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.intent"))
        .withRequestBody(containing(fragment))
        .willReturn(ModelStubs.anthropicAnswer(answer, 1200, 150)));
  }

  /** Every model call fails: the rule-based fallback decides. */
  protected void modelDown() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.status(500)));
  }

  private static String quoted(String s) {
    return s == null ? "null" : "\"" + s.replace("\"", "\\\"") + "\"";
  }

  protected Map<String, Object> order(String tenant, String orderId) {
    return jdbc.sql("select status, payment, data_quality, delivery_address from orders where tenant = ? and order_id = ?")
        .params(tenant, orderId).query().singleRow();
  }

  protected String status(String tenant, String orderId) {
    return (String) order(tenant, orderId).get("status");
  }

  /** Fails clearly when the imported data is not what a test assumes. */
  protected void assumeStatus(String tenant, String orderId, String status, String payment) {
    Map<String, Object> o = order(tenant, orderId);
    assertThat(o.get("status")).as("precondition: " + tenant + "/" + orderId + " status").isEqualTo(status);
    assertThat(o.get("data_quality")).as("precondition: actionable").isNotEqualTo("UNDECIDED");
    if (payment != null) {
      assertThat(o.get("payment")).as("precondition: " + tenant + "/" + orderId + " payment").isEqualTo(payment);
    }
  }

  protected long count(String sql, Object... params) {
    return jdbc.sql(sql).params(params).query(Long.class).single();
  }

  protected List<Map<String, Object>> handovers(String tenant, String fromE164) {
    return jdbc.sql("select id, reason, status, jsonb_array_length(notes) as notes from handover"
            + " where tenant = ? and from_e164 = ? order by created_at")
        .params(tenant, fromE164).query().listOfRows();
  }

  protected Map<String, Object> audit(String tenant, String action, String subjectId) {
    return jdbc.sql("select actor_type, actor_id, subject_type, policy_version, inputs::text as inputs,"
            + " output::text as output, output->>'result' as result from audit_entry"
            + " where tenant = ? and action = ? and subject_id = ? order by at desc limit 1")
        .params(tenant, action, subjectId).query().singleRow();
  }

  protected static void action(JsonNode response, String type, String orderId, String result) {
    JsonNode actions = response.path("actions");
    assertThat(actions).as(response.toString()).hasSize(1);
    assertThat(actions.get(0).path("type").asText()).isEqualTo(type);
    if (orderId == null) {
      assertThat(actions.get(0).path("orderId").isNull()).as(response.toString()).isTrue();
    } else {
      assertThat(actions.get(0).path("orderId").asText()).isEqualTo(orderId);
    }
    assertThat(actions.get(0).path("result").asText()).as(response.toString()).isEqualTo(result);
  }

  protected static String text(JsonNode response) {
    return response.path("reply").path("text").asText();
  }

  protected ResponseEntity<String> admin(HttpMethod method, String path, String body) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(Containers.ADMIN_TOKEN);
    headers.setContentType(MediaType.APPLICATION_JSON);
    return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
  }
}
