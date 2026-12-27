package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.core.resilience.Fault;
import com.orderdesk.core.resilience.FaultInjector;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.Webhook;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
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
 * F19 / U7-I1, U7-I2: when the webhook's total budget runs out before anything is decided, nothing
 * is decided. The customer gets the SAFE_FAILURE template in their language, a SYSTEM_FAULT
 * handover is opened, and event.failed_safe names the fault. No model keys: the rules understand.
 * A 2 s budget with the db-slow fault (3 s) runs out; without the fault the same budget is enough.
 * Own database. Customers: bytekart ORD-1011 (+8801739962626, PLACED), aurora ORD-1020 (+8801715032582).
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.report-path=target/test-reports/budget-cleaning-report.md",
      "orderdesk.webhook.total-budget=2s",
      "orderdesk.webhook.reserve=500ms",
      "orderdesk.llm.message-budget=1s",
      "orderdesk.faults.db-delay=3s"
    })
@Import(FixedClockConfig.class)
class F19TimeBudgetIT {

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
  @Autowired private FaultInjector faults;
  private final ObjectMapper json = new ObjectMapper();

  @AfterEach
  void noFaults() {
    faults.reset();
  }

  private static String event(String id, String tenant, String from, int seq, String text) {
    return "{\"event_id\":\"" + id + "\",\"tenant\":\"" + tenant + "\",\"from\":\"" + from + "\",\"seq\":" + seq
        + ",\"sent_at\":\"2026-12-21T09:30:00+06:00\",\"text\":\"" + text + "\"}";
  }

  private JsonNode post(String body) throws Exception {
    ResponseEntity<String> r = Webhook.post(http, body);
    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
    return json.readTree(r.getBody());
  }

  @Test
  void aTurnOverBudgetDecidesNothingAndHandsOver() throws Exception {
    faults.override(Set.of(Fault.DB_SLOW));
    String body = event("u7-tb-1", "bytekart", "+8801739962626", 1, "amar order ORD-1011 ta cancel kore din please");

    JsonNode r = post(body);

    assertThat(r.path("status").asText()).isEqualTo("FAILED_SAFE");
    assertThat(r.path("actions")).isEmpty();
    assertThat(r.path("reply").path("language").asText()).isEqualTo("BANGLISH");
    assertThat(r.path("reply").path("text").asText()).isNotBlank().doesNotContainIgnoringCase("cancel");
    assertThat(jdbc.sql("select status from orders where tenant = 'bytekart' and order_id = 'ORD-1011'")
        .query(String.class).single()).as("nothing was cancelled").isEqualTo("PLACED");

    List<Map<String, Object>> handovers = jdbc.sql(
            "select reason, status from handover where tenant = 'bytekart' and from_e164 = '+8801739962626'")
        .query().listOfRows();
    assertThat(handovers).singleElement().satisfies(h -> {
      assertThat(h.get("reason")).isEqualTo("SYSTEM_FAULT");
      assertThat(h.get("status")).isEqualTo("OPEN");
    });

    String output = jdbc.sql("select output::text from audit_entry where tenant = 'bytekart'"
            + " and action = 'event.failed_safe' and subject_id = 'u7-tb-1'")
        .query(String.class).single();
    assertThat(json.readTree(output).path("fault").asText()).isEqualTo("BUDGET_EXCEEDED");

    // The channel's retry gets the stored safe reply, not a second attempt.
    JsonNode again = post(body);
    assertThat(again.path("status").asText()).isEqualTo("DUPLICATE");
    assertThat(again.path("reply").path("text").asText()).isEqualTo(r.path("reply").path("text").asText());
    assertThat(jdbc.sql("select status from orders where tenant = 'bytekart' and order_id = 'ORD-1011'")
        .query(String.class).single()).isEqualTo("PLACED");
  }

  @Test
  void theSameBudgetIsEnoughWithoutTheFault() throws Exception {
    JsonNode r = post(event("u7-tb-2", "aurora", "+8801715032582", 1, "ORD-1020 er status ki?"));

    assertThat(r.path("status").asText()).isEqualTo("PROCESSED");
    assertThat(r.path("actions").toString()).contains("LOOKUP").contains("ORD-1020");
    assertThat(jdbc.sql("select count(*) from handover where tenant = 'aurora' and from_e164 = '+8801715032582'")
        .query(Long.class).single()).isZero();
  }
}
