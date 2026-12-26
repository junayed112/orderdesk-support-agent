package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.Webhook;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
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

/** Plan cases 7 and 8: the same event at the same moment runs once; a slow first copy gives 202. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.import-on-startup=false",
      "orderdesk.webhook.duplicate-wait=2s"
    })
@Import({FixedClockConfig.class, ControllableEventHandler.Config.class})
class F05ConcurrentDuplicateIT {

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
  void tenCopiesAtOnceRunTheHandlerOnce() throws Exception {
    ControllableEventHandler.delayMillis = 300;
    String body = event("c-1", "+8801711000201", 1);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<ResponseEntity<String>>> futures = new ArrayList<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
      for (int i = 0; i < 10; i++) {
        futures.add(
            pool.submit(() -> {
              start.await();
              return post(body);
            }));
      }
      start.countDown();
      List<String> statuses = new ArrayList<>();
      JsonNode reference = null;
      for (Future<ResponseEntity<String>> f : futures) {
        ResponseEntity<String> r = f.get();
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode node = json.readTree(r.getBody());
        statuses.add(node.path("status").asText());
        ((ObjectNode) node).remove("status");
        if (reference == null) {
          reference = node;
        }
        assertThat(node).isEqualTo(reference);
      }
      assertThat(statuses).filteredOn("PROCESSED"::equals).hasSize(1);
      assertThat(statuses).filteredOn("DUPLICATE"::equals).hasSize(9);
    }

    assertThat(ControllableEventHandler.CALLS.get()).isEqualTo(1);
    assertThat(
            count(
                "select count(*) from audit_entry where action = 'event.processed' and subject_id = 'c-1'"))
        .isEqualTo(1);
    assertThat(
            count(
                "select count(*) from audit_entry where action = 'event.duplicate' and subject_id = 'c-1'"))
        .isEqualTo(9);
  }

  @Test
  void aCopyArrivingWhileTheFirstRunsLongerThanTheWaitGets202() throws Exception {
    ControllableEventHandler.delayMillis = 4000;
    String body = event("c-2", "+8801711000202", 1);
    try (ExecutorService pool = Executors.newFixedThreadPool(1)) {
      Future<ResponseEntity<String>> first = pool.submit(() -> post(body));
      // Wait until the first copy has stored the event and is running (not a fixed sleep: the
      // first request of a fresh context can take longer than any guess).
      long until = System.nanoTime() + 10_000_000_000L;
      while (ControllableEventHandler.CALLS.get() == 0 && System.nanoTime() < until) {
        Thread.sleep(20);
      }
      assertThat(ControllableEventHandler.CALLS.get()).as("first copy is running").isEqualTo(1);

      long started = System.nanoTime();
      ResponseEntity<String> second = post(body);
      long waitedMs = (System.nanoTime() - started) / 1_000_000;

      assertThat(second.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
      JsonNode node = json.readTree(second.getBody());
      assertThat(node.path("eventId").asText()).isEqualTo("c-2");
      assertThat(node.path("status").asText()).isEqualTo("PROCESSING");
      assertThat(waitedMs).as("waited about duplicate-wait (2 s)").isBetween(1500L, 3500L);

      assertThat(status(first.get())).isEqualTo("PROCESSED");
    }
    ResponseEntity<String> third = post(body);
    assertThat(third.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(status(third)).isEqualTo("DUPLICATE");
    assertThat(ControllableEventHandler.CALLS.get()).isEqualTo(1);
  }
}
