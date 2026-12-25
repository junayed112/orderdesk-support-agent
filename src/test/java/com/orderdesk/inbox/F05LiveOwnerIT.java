package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.Containers;
import com.orderdesk.support.MutableClockConfig;
import com.orderdesk.support.Webhook;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
 * Review findings 1 and 2: an expired lease does not by itself mean the owner crashed. A live
 * owner, whether processing or waiting for its conversation's turn, must not be taken over, and the
 * handler must run once. The clock is moved past the 30 s lease while the owner is alive.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.import-on-startup=false",
      "orderdesk.webhook.duplicate-wait=8s",
      "orderdesk.webhook.processing-lease=30s"
    })
@Import({MutableClockConfig.class, ControllableEventHandler.Config.class})
class F05LiveOwnerIT {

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

  private static void awaitCalls(int n) throws InterruptedException {
    long until = System.nanoTime() + 10_000_000_000L;
    while (ControllableEventHandler.CALLS.get() < n && System.nanoTime() < until) {
      Thread.sleep(20);
    }
    assertThat(ControllableEventHandler.CALLS.get()).isEqualTo(n);
  }

  @Test
  void anOwnerStillProcessingAfterItsLeaseIsNotTakenOver() throws Exception {
    ControllableEventHandler.delayMillis = 2500;
    String body = event("o-1", "+8801711000701", 1);
    try (ExecutorService pool = Executors.newFixedThreadPool(1)) {
      Future<ResponseEntity<String>> first = pool.submit(() -> post(body));
      awaitCalls(1);
      MutableClockConfig.CLOCK.advance(Duration.ofSeconds(31));

      ResponseEntity<String> redelivery = post(body);

      assertThat(redelivery.getStatusCode()).isEqualTo(HttpStatus.OK);
      assertThat(status(redelivery)).isEqualTo("DUPLICATE");
      assertThat(status(first.get())).isEqualTo("PROCESSED");
    }
    assertThat(ControllableEventHandler.CALLS.get()).as("handler ran once").isEqualTo(1);
    assertThat(
            count(
                "select count(*) from audit_entry where action = 'event.processed' and subject_id = 'o-1'"))
        .isEqualTo(1);
  }

  @Test
  void anOwnerWaitingForItsTurnKeepsItsLease() throws Exception {
    ControllableEventHandler.delayMillis = 2000;
    String a = event("o-2", "+8801711000702", 1);
    String b = event("o-3", "+8801711000702", 2);
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      Future<ResponseEntity<String>> first = pool.submit(() -> post(a));
      awaitCalls(1);
      Future<ResponseEntity<String>> second = pool.submit(() -> post(b));
      long until = System.nanoTime() + 5_000_000_000L;
      while (count("select count(*) from inbound_event where event_id = 'o-3'") == 0
          && System.nanoTime() < until) {
        Thread.sleep(20);
      }
      MutableClockConfig.CLOCK.advance(Duration.ofSeconds(31));
      Thread.sleep(300); // o-3 is waiting for its turn and renews its lease meanwhile

      ResponseEntity<String> redelivery = post(b);

      assertThat(redelivery.getStatusCode()).isEqualTo(HttpStatus.OK);
      assertThat(status(redelivery)).isEqualTo("DUPLICATE");
      assertThat(status(first.get())).isEqualTo("PROCESSED");
      assertThat(status(second.get())).isEqualTo("PROCESSED");
    }
    assertThat(ControllableEventHandler.CALLS.get()).as("o-2 and o-3 once each").isEqualTo(2);
    assertThat(
            count(
                "select count(*) from audit_entry where action = 'event.processed' and subject_id = 'o-3'"))
        .isEqualTo(1);
  }
}
