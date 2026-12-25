package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.Webhook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/** Plan case 10: a handler failure gives a stored FAILED_SAFE reply and changes nothing else. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.import-on-startup=false",
      "orderdesk.webhook.duplicate-wait=1s"
    })
@Import({FixedClockConfig.class, ControllableEventHandler.Config.class})
class F05SafeFailureIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();

  static {
    OWN_POSTGRES.start();
  }

  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;

  private final ObjectMapper json = new ObjectMapper();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
  }

  @BeforeEach
  void reset() {
    ControllableEventHandler.reset();
  }

  private static String event(String id, String phone, int seq) {
    return "{\"event_id\":\""
        + id
        + "\",\"tenant\":\"aurora\",\"from\":\""
        + phone
        + "\",\"seq\":"
        + seq
        + ",\"sent_at\":\"2026-12-21T10:00:00+06:00\",\"text\":\"message "
        + id
        + "\"}";
  }

  private ResponseEntity<String> post(String body) {
    return Webhook.post(http, body);
  }

  private String status(ResponseEntity<String> r) throws Exception {
    return json.readTree(r.getBody()).path("status").asText();
  }

  private long count(String sql) {
    return jdbc.sql(sql).query(Long.class).single();
  }

  @Test
  void handlerFailureIsAStoredSafeReply() throws Exception {
    ControllableEventHandler.fail = true;
    String body = event("f-1", "+8801711000401", 4);

    ResponseEntity<String> r = post(body);

    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode node = json.readTree(r.getBody());
    assertThat(node.path("status").asText()).isEqualTo("FAILED_SAFE");
    assertThat(node.path("reply").path("text").asText()).containsIgnoringCase("person");
    assertThat(node.path("actions")).isEmpty();
    assertThat(
            count(
                "select count(*) from audit_entry where action = 'event.failed_safe' and subject_id = 'f-1'"))
        .isEqualTo(1);
    assertThat(
            count(
                "select count(*) from audit_entry where action = 'event.processed' and subject_id = 'f-1'"))
        .isZero();
    assertThat(
            count(
                "select last_seq from conversation where tenant = 'aurora' and from_e164 = '+8801711000401'"))
        .as("the failed processing rolled back")
        .isZero();
    assertThat(
            jdbc.sql("select outcome from inbound_event where event_id = 'f-1'")
                .query(String.class)
                .single())
        .isEqualTo("FAILED_SAFE");

    ControllableEventHandler.fail = false;
    ResponseEntity<String> again = post(body);
    JsonNode repeat = json.readTree(again.getBody());
    assertThat(repeat.path("status").asText()).isEqualTo("DUPLICATE");
    assertThat(repeat.path("reply")).isEqualTo(node.path("reply"));
    assertThat(ControllableEventHandler.CALLS.get()).as("a redelivery runs nothing").isEqualTo(1);
  }

  @Test
  void aDatabaseErrorIsA503AndTheRetryProcessesTheEventAtOnce() throws Exception {
    // Review finding: a passing database error must not become a stored FAILED_SAFE, and the
    // retry must not wait for the 30 s lease (it would get 202 after the 1 s duplicate wait).
    ControllableEventHandler.failWith = new DataAccessResourceFailureException("connection lost");
    String body = event("f-2", "+8801711000402", 1);

    ResponseEntity<String> r = post(body);

    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(r.getHeaders().getContentType().toString()).contains("problem+json");
    assertThat(json.readTree(r.getBody()).path("detail").asText()).contains("retry");
    assertThat(
            jdbc.sql("select state from inbound_event where event_id = 'f-2'")
                .query(String.class)
                .single())
        .isEqualTo("PROCESSING");
    assertThat(
            count(
                "select count(*) from inbound_event where event_id = 'f-2' and lease_until < '2026-12-21T04:00:00Z'"))
        .as("lease given up")
        .isEqualTo(1);
    assertThat(count("select count(*) from audit_entry where subject_id = 'f-2'")).isZero();

    ControllableEventHandler.failWith = null;
    ResponseEntity<String> retry = post(body);

    assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(status(retry)).isEqualTo("PROCESSED");
    assertThat(ControllableEventHandler.CALLS.get()).isEqualTo(2);
    assertThat(
            count(
                "select count(*) from audit_entry where action = 'event.processed' and subject_id = 'f-2'"))
        .isEqualTo(1);
  }
}
