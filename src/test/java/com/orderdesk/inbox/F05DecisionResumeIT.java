package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.agent.Intent;
import com.orderdesk.agent.MessageUnderstanding;
import com.orderdesk.agent.ReplyFacts;
import com.orderdesk.agent.ReplyKind;
import com.orderdesk.agent.Understanding;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.Webhook;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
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
 * U4-I7: the app crashed after storing the decision (TX2) and before the reply (TX3). A redelivery
 * after the lease expired resumes at the reply from the stored decision: it does not understand or
 * decide again, and last_seq is not touched a second time.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.import-on-startup=false"
    })
@Import({FixedClockConfig.class, ControllableEventHandler.Config.class})
class F05DecisionResumeIT {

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
  @Autowired private ObjectMapper appJson;
  private final ObjectMapper json = new ObjectMapper();

  @BeforeEach
  void reset() {
    ControllableEventHandler.reset();
  }

  @Test
  void aStoredDecisionIsResumedNotRecomputed() throws Exception {
    String body = "{\"event_id\":\"r-1\",\"tenant\":\"aurora\",\"from\":\"+8801711000901\",\"seq\":1,"
        + "\"sent_at\":\"2026-12-21T10:00:00+06:00\",\"text\":\"I want to talk to a human\"}";
    InboundEvent e = new InboundEventParser(Set.of("aurora", "bytekart", "greenleaf"), 4000).parse(body);
    OffsetDateTime now = OffsetDateTime.ofInstant(FixedClockConfig.NOW, ZoneOffset.UTC);

    StoredDecision decision = new StoredDecision(
        new Understanding(new MessageUnderstanding(ReplyLanguage.EN, Intent.HANDOVER, null, null, null, 0.9, false),
            "model:claude-haiku-5-5", false, false, false, false),
        Arrival.IN_ORDER, 0,
        new HandlerResult(new ReplyFacts(ReplyKind.REQUEST_RECORDED, ReplyLanguage.EN, null, List.of(), true, "aurora@v2"),
            List.of(), "model:claude-haiku-5-5", EventStatus.PROCESSED));

    jdbc.sql("insert into conversation (tenant, from_e164, last_seq, handover_open, created_at, updated_at)"
            + " values ('aurora', '+8801711000901', 1, false, :now, :now)")
        .param("now", now).update();
    jdbc.sql("insert into inbound_event (tenant, event_id, from_e164, seq, sent_at, text, body_hash, received_at,"
            + " state, lease_until, decision, decided_at)"
            + " values ('aurora', 'r-1', '+8801711000901', 1, :sent, :text, :hash, :received, 'PROCESSING', :lease,"
            + " cast(:decision as jsonb), :decided)")
        .param("sent", OffsetDateTime.ofInstant(e.sentAt(), ZoneOffset.UTC))
        .param("text", e.text())
        .param("hash", e.bodyHash())
        .param("received", now.minusMinutes(1))
        .param("lease", now.minusSeconds(1))
        .param("decision", appJson.writeValueAsString(decision))
        .param("decided", now.minusSeconds(50))
        .update();

    ResponseEntity<String> r = Webhook.post(http, body);

    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode reply = json.readTree(r.getBody());
    assertThat(reply.path("status").asText()).isEqualTo("PROCESSED");
    assertThat(reply.path("decidedBy").asText()).as("the stored decision's source").isEqualTo("model:claude-haiku-5-5");
    assertThat(reply.path("policyVersion").asText()).isEqualTo("aurora@v2");
    assertThat(reply.path("reply").path("language").asText()).isEqualTo("EN");
    assertThat(reply.path("reply").path("text").asText()).isNotBlank();

    assertThat(ControllableEventHandler.CALLS.get()).as("the decision step did not run again").isZero();
    assertThat(count("select count(*) from audit_entry where subject_id = 'r-1' and action = 'message.understood'"))
        .as("not understood again").isZero();
    assertThat(count("select count(*) from audit_entry where subject_id = 'r-1' and action = 'event.processed'"))
        .isEqualTo(1);
    assertThat(count("select last_seq from conversation where from_e164 = '+8801711000901'")).isEqualTo(1);
    assertThat(jdbc.sql("select state from inbound_event where event_id = 'r-1'").query(String.class).single())
        .isEqualTo("DONE");
  }

  private long count(String sql) {
    return jdbc.sql(sql).query(Long.class).single();
  }
}
