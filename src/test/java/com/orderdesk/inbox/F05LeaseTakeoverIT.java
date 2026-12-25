package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.Webhook;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
 * Plan case 9 (Q5): a row left PROCESSING by a crash. With an expired lease a redelivery takes it
 * over and runs it once; with a valid lease it waits and gets 202. Lease times use the injected
 * clock (fixed at 2026-12-21T04:00:00Z), not the database clock.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.import-on-startup=false",
      "orderdesk.webhook.duplicate-wait=1s"
    })
@Import({FixedClockConfig.class, ControllableEventHandler.Config.class})
class F05LeaseTakeoverIT {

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

  private void leaveProcessingRow(String body, OffsetDateTime leaseUntil) {
    InboundEvent e =
        new InboundEventParser(Set.of("aurora", "bytekart", "greenleaf"), 4000).parse(body);
    OffsetDateTime now = OffsetDateTime.ofInstant(FixedClockConfig.NOW, ZoneOffset.UTC);
    jdbc.sql(
            "insert into conversation (tenant, from_e164, last_seq, handover_open, created_at, updated_at)"
                + " values (:t, :p, 0, false, :now, :now) on conflict do nothing")
        .param("t", e.tenant())
        .param("p", e.fromE164())
        .param("now", now)
        .update();
    jdbc.sql(
            "insert into inbound_event (tenant, event_id, from_e164, seq, sent_at, text, body_hash, received_at, state, lease_until)"
                + " values (:t, :id, :p, :seq, :sent, :text, :hash, :received, 'PROCESSING', :lease)")
        .param("t", e.tenant())
        .param("id", e.eventId())
        .param("p", e.fromE164())
        .param("seq", e.seq())
        .param("sent", OffsetDateTime.ofInstant(e.sentAt(), ZoneOffset.UTC))
        .param("text", e.text())
        .param("hash", e.bodyHash())
        .param("received", now.minusMinutes(5))
        .param("lease", leaseUntil)
        .update();
  }

  @Test
  void expiredLeaseIsTakenOverAndProcessedOnce() throws Exception {
    String body = event("l-1", "+8801711000301", 1);
    leaveProcessingRow(
        body, OffsetDateTime.ofInstant(FixedClockConfig.NOW, ZoneOffset.UTC).minusSeconds(1));

    ResponseEntity<String> r = post(body);

    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(status(r)).isEqualTo("PROCESSED");
    assertThat(ControllableEventHandler.CALLS.get()).isEqualTo(1);
    assertThat(
            jdbc.sql("select state from inbound_event where event_id = 'l-1'")
                .query(String.class)
                .single())
        .isEqualTo("DONE");
    assertThat(status(post(body))).isEqualTo("DUPLICATE");
    assertThat(ControllableEventHandler.CALLS.get()).isEqualTo(1);
  }

  @Test
  void validLeaseMeansAnotherCopyIsRunningSoTheRedeliveryWaitsAndGets202() throws Exception {
    String body = event("l-2", "+8801711000302", 1);
    leaveProcessingRow(
        body, OffsetDateTime.ofInstant(FixedClockConfig.NOW, ZoneOffset.UTC).plusSeconds(30));

    ResponseEntity<String> r = post(body);

    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(status(r)).isEqualTo("PROCESSING");
    assertThat(ControllableEventHandler.CALLS.get()).isZero();
  }
}
