package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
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

/**
 * Plan case 14 (U3-I3): one conversation runs one event at a time; conversations run in parallel.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.import-on-startup=false",
      "orderdesk.webhook.duplicate-wait=10s"
    })
@Import({FixedClockConfig.class, ControllableEventHandler.Config.class})
class F06ConversationLockIT {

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
  void eventsOfOneConversationNeverOverlap() throws Exception {
    ControllableEventHandler.delayMillis = 300;
    List<String> bodies = new ArrayList<>();
    for (int seq = 1; seq <= 5; seq++) {
      bodies.add(event("k-a" + seq, "+8801711000501", seq));
    }
    bodies.add(event("k-b1", "+8801711000502", 1));
    bodies.add(event("k-c1", "+8801711000503", 1));
    CountDownLatch start = new CountDownLatch(1);
    List<Future<ResponseEntity<String>>> futures = new ArrayList<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(bodies.size())) {
      for (String b : bodies) {
        futures.add(
            pool.submit(() -> {
              start.await();
              return post(b);
            }));
      }
      start.countDown();
      for (Future<ResponseEntity<String>> f : futures) {
        assertThat(f.get().getStatusCode()).isEqualTo(HttpStatus.OK);
      }
    }

    assertThat(ControllableEventHandler.CALLS.get()).isEqualTo(7);
    assertThat(ControllableEventHandler.MAX_PER_CONVERSATION.get())
        .as("one at a time per conversation")
        .isEqualTo(1);
    assertThat(ControllableEventHandler.MAX_ACTIVE.get())
        .as("other conversations ran in parallel")
        .isGreaterThanOrEqualTo(2);
    assertThat(count("select last_seq from conversation where from_e164 = '+8801711000501'"))
        .isEqualTo(5);
    assertThat(
            count(
                "select count(*) from inbound_event where from_e164 = '+8801711000501' and arrival = 'IN_ORDER'"))
        .as("the highest seq is always in order")
        .isGreaterThanOrEqualTo(1);
  }

  @Test
  void aNewMessageIsStoredAtOnceWhileItsConversationIsBusy() throws Exception {
    // Regression (bolt-implement): storing an event must not wait for another event of the same
    // conversation to finish processing; only the processing itself is one at a time.
    ControllableEventHandler.delayMillis = 3000;
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      Future<ResponseEntity<String>> busy =
          pool.submit(() -> post(event("w-1", "+8801711000601", 1)));
      long until = System.nanoTime() + 10_000_000_000L;
      while (ControllableEventHandler.CALLS.get() == 0 && System.nanoTime() < until) {
        Thread.sleep(20);
      }
      Future<ResponseEntity<String>> next =
          pool.submit(() -> post(event("w-2", "+8801711000601", 2)));

      long storedWithin = System.nanoTime() + 1_000_000_000L;
      long stored = 0;
      while (stored == 0 && System.nanoTime() < storedWithin) {
        stored = count("select count(*) from inbound_event where event_id = 'w-2'");
        Thread.sleep(20);
      }
      assertThat(stored).as("w-2 stored within 1 s while w-1 is still processing").isEqualTo(1);
      assertThat(ControllableEventHandler.CALLS.get()).as("w-2 waits for its turn").isEqualTo(1);

      assertThat(busy.get().getStatusCode()).isEqualTo(HttpStatus.OK);
      assertThat(next.get().getStatusCode()).isEqualTo(HttpStatus.OK);
    }
    assertThat(ControllableEventHandler.MAX_PER_CONVERSATION.get()).isEqualTo(1);
  }
}
