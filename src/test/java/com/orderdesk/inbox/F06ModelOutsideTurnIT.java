package com.orderdesk.inbox;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.support.Containers;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.Webhook;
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
 * U4-I6 (plan Q3): no model call runs while the conversation's turn is held. A slow model for
 * event A — while understanding it, or while writing its reply — does not delay event B of the
 * same conversation. Decisions still use current state: A, decided after B, is STALE.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.import-on-startup=false"
    })
@Import(FixedClockConfig.class)
class F06ModelOutsideTurnIT {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();

  static {
    OWN_POSTGRES.start();
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
    registry.add("orderdesk.llm.primary.api-key", () -> ModelStubs.ANTHROPIC_KEY);
    registry.add("orderdesk.llm.primary.base-url", ModelStubs.SERVER::baseUrl);
    registry.add("orderdesk.llm.call-timeout", () -> "6s");
    registry.add("orderdesk.llm.message-budget", () -> "12s");
  }

  @Autowired private TestRestTemplate http;
  @Autowired private JdbcClient jdbc;
  private final ObjectMapper json = new ObjectMapper();

  private static final String INTENT =
      "{\"language\":\"EN\",\"intent\":\"OTHER\",\"orderId\":null,\"newAddress\":null,\"reason\":null,"
          + "\"confidence\":0.9,\"injectionSuspected\":false}";

  @BeforeEach
  void stubs() {
    ModelStubs.SERVER.resetAll();
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().atPriority(5)
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.intent"))
        .willReturn(ModelStubs.anthropicAnswer(INTENT)));
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().atPriority(5)
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.text"))
        .willReturn(ModelStubs.anthropicAnswer("{\"text\":\"Thanks for your message.\"}")));
  }

  private static String event(String id, String phone, int seq) {
    return "{\"event_id\":\"" + id + "\",\"tenant\":\"aurora\",\"from\":\"" + phone + "\",\"seq\":" + seq
        + ",\"sent_at\":\"2026-12-21T10:00:00+06:00\",\"text\":\"message " + id + "\"}";
  }

  private void await(String sql) throws InterruptedException {
    long until = System.nanoTime() + 10_000_000_000L;
    while (jdbc.sql(sql).query(Long.class).single() == 0 && System.nanoTime() < until) {
      Thread.sleep(20);
    }
    assertThat(jdbc.sql(sql).query(Long.class).single()).as(sql).isEqualTo(1);
  }

  private String arrival(String id) {
    return jdbc.sql("select arrival from inbound_event where event_id = :id").param("id", id).query(String.class).single();
  }

  @Test
  void aSlowUnderstandingOfADoesNotDelayB() throws Exception {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().atPriority(1)
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.intent"))
        .withRequestBody(containing("message w-a"))
        .willReturn(ModelStubs.anthropicAnswer(INTENT).withFixedDelay(2500)));

    try (ExecutorService pool = Executors.newFixedThreadPool(1)) {
      Future<ResponseEntity<String>> a = pool.submit(() -> Webhook.post(http, event("w-a", "+8801711000801", 1)));
      await("select count(*) from inbound_event where event_id = 'w-a'");

      long started = System.nanoTime();
      ResponseEntity<String> b = Webhook.post(http, event("w-b", "+8801711000801", 2));
      long tookMs = (System.nanoTime() - started) / 1_000_000;

      assertThat(b.getStatusCode()).isEqualTo(HttpStatus.OK);
      assertThat(tookMs).as("B did not wait for A's model call").isLessThan(2000);
      assertThat(a.isDone()).as("A is still being understood").isFalse();
      assertThat(a.get().getStatusCode()).isEqualTo(HttpStatus.OK);
    }
    assertThat(arrival("w-b")).isEqualTo("IN_ORDER");
    assertThat(arrival("w-a")).as("decided after B, on current state").isEqualTo("STALE");
  }

  @Test
  void aSlowReplyForCDoesNotDelayD() throws Exception {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().atPriority(1)
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.text"))
        .withRequestBody(containing("message w-c"))
        .willReturn(ModelStubs.anthropicAnswer("{\"text\":\"Thanks for your message.\"}").withFixedDelay(2500)));

    try (ExecutorService pool = Executors.newFixedThreadPool(1)) {
      Future<ResponseEntity<String>> c = pool.submit(() -> Webhook.post(http, event("w-c", "+8801711000802", 1)));
      await("select count(*) from inbound_event where event_id = 'w-c' and decided_at is not null");

      long started = System.nanoTime();
      ResponseEntity<String> d = Webhook.post(http, event("w-d", "+8801711000802", 2));
      long tookMs = (System.nanoTime() - started) / 1_000_000;

      assertThat(d.getStatusCode()).isEqualTo(HttpStatus.OK);
      assertThat(tookMs).as("D did not wait for C's reply").isLessThan(2000);
      assertThat(c.isDone()).as("C's reply is still being written").isFalse();
      assertThat(json.readTree(c.get().getBody()).path("status").asText()).isEqualTo("PROCESSED");
    }
    assertThat(arrival("w-c")).isEqualTo("IN_ORDER");
    assertThat(arrival("w-d")).isEqualTo("IN_ORDER");
  }
}
