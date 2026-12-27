package com.orderdesk.support;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Helpers for the U6 money tests. The concrete bases ({@link StubbedPaymentsTest},
 * {@link RealPaymentsTest}) each own a PostgreSQL, so refunds of one never reach the other's worker.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "orderdesk.admin.token=" + Containers.ADMIN_TOKEN,
      "orderdesk.webhook.secret=" + Containers.WEBHOOK_SECRET,
      "orderdesk.orders.report-path=target/test-reports/money-cleaning-report.md"
    })
public abstract class MoneyTestSupport {

  public static final String MODEL = "model:" + ModelStubs.PRIMARY_MODEL;
  /** Test-only password of every test approver; only its BCrypt hash reaches the app. */
  public static final String APPROVER_PASSWORD = "approver-test-password";
  private static final String SENT_AT = "2026-12-21T09:30:00+06:00";

  @Autowired protected TestRestTemplate http;
  @Autowired protected JdbcClient jdbc;
  @Autowired private CircuitBreakerRegistry circuitBreakers;
  protected final ObjectMapper json = new ObjectMapper();

  /** alice and carol approve aurora; bob approves bytekart and greenleaf. */
  static void approvers(DynamicPropertyRegistry registry) {
    String hash = new BCryptPasswordEncoder().encode(APPROVER_PASSWORD);
    registry.add("orderdesk.approvers", () ->
        "[{\"username\":\"alice\",\"passwordHash\":\"" + hash + "\",\"tenants\":[\"aurora\"]},"
            + "{\"username\":\"carol\",\"passwordHash\":\"" + hash + "\",\"tenants\":[\"aurora\"]},"
            + "{\"username\":\"bob\",\"passwordHash\":\"" + hash + "\",\"tenants\":[\"bytekart\",\"greenleaf\"]}]");
  }

  @BeforeEach
  void resetStubsAndBreakers() {
    ModelStubs.SERVER.resetAll();
    circuitBreakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
    parkRefundsOfEarlierTests();
  }

  /**
   * The subclasses of a base share one database, and a round claims at most a few refunds. Refunds
   * that earlier tests left due were claimed instead of the test's own, depending on the class order
   * (on the Linux CI runner: F18RecoveryRunnerIT, expected SUCCEEDED, was APPROVED). Each test starts
   * with nothing else due and no expired lease to recover.
   */
  private void parkRefundsOfEarlierTests() {
    jdbc.sql("update refund set next_attempt_at = timestamptz '9999-01-01 00:00:00+00',"
            + " lease_until = case when state = 'SENDING' then timestamptz '9999-01-01 00:00:00+00' else lease_until end"
            + " where state in ('APPROVED', 'SENDING')")
        .update();
  }

  // --- webhook -------------------------------------------------------------------------------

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

  protected JsonNode post(String body) {
    ResponseEntity<String> r = Webhook.post(http, body);
    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
    return read(r.getBody());
  }

  protected JsonNode send(String eventId, String tenant, String from, int seq, String text) {
    return post(event(eventId, tenant, from, seq, text));
  }

  /** The model's intent answer for any message containing {@code fragment}. */
  protected void understands(String fragment, String language, String intent, String orderId, String reason,
      double confidence) {
    String answer = "{\"language\":\"" + language + "\",\"intent\":\"" + intent + "\",\"orderId\":"
        + quoted(orderId) + ",\"newAddress\":null,\"reason\":" + quoted(reason)
        + ",\"confidence\":" + confidence + ",\"injectionSuspected\":false}";
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.intent"))
        .withRequestBody(containing(fragment))
        .willReturn(ModelStubs.anthropicAnswer(answer, 1200, 150)));
  }

  protected void refundRequest(String fragment, String language, String orderId, String reason) {
    understands(fragment, language, "REFUND_REQUEST", orderId, reason, 0.9);
  }

  /** The single action of a response. */
  protected static JsonNode action(JsonNode response) {
    assertThat(response.path("actions")).as(response.toString()).hasSize(1);
    return response.path("actions").get(0);
  }

  protected static String text(JsonNode response) {
    return response.path("reply").path("text").asText();
  }

  // --- approvals -----------------------------------------------------------------------------

  protected ResponseEntity<String> asApprover(String user, HttpMethod method, String path, String body) {
    HttpHeaders headers = new HttpHeaders();
    if (user != null) {
      headers.setBasicAuth(user, APPROVER_PASSWORD);
    }
    headers.setContentType(MediaType.APPLICATION_JSON);
    return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
  }

  protected ResponseEntity<String> decide(String user, UUID refundId, String decision, String reason) {
    return asApprover(user, HttpMethod.POST, "/api/approvals/" + refundId + "/decision",
        "{\"decision\":\"" + decision + "\",\"reason\":" + quoted(reason) + "}");
  }

  // --- database ------------------------------------------------------------------------------

  protected Map<String, Object> refund(String tenant, String orderId) {
    return jdbc.sql("select id, amount_bdt, reason, evidence, forced_reason, state, idempotency_key,"
            + " requested_event_id, policy_version, decided_by, provider_refund_id, attempts, last_error"
            + " from refund where tenant = ? and order_id = ?")
        .params(tenant, orderId).query().singleRow();
  }

  protected UUID refundId(String tenant, String orderId) {
    return (UUID) refund(tenant, orderId).get("id");
  }

  protected String state(UUID refundId) {
    return jdbc.sql("select state from refund where id = ?").param(refundId).query(String.class).single();
  }

  protected long count(String sql, Object... params) {
    return jdbc.sql(sql).params(params).query(Long.class).single();
  }

  protected List<Map<String, Object>> audits(String tenant, String action, String subjectId) {
    return jdbc.sql("select actor_type, actor_id, subject_type, policy_version, inputs::text as inputs,"
            + " output::text as output from audit_entry where tenant = ? and action = ? and subject_id = ?"
            + " order by at, id")
        .params(tenant, action, subjectId).query().listOfRows();
  }

  protected List<Map<String, Object>> outbound(String tenant, UUID refundId) {
    return jdbc.sql("select to_e164, text, language, cause from outbound_message where tenant = ? and refund_id = ?"
            + " order by created_at").params(tenant, refundId).query().listOfRows();
  }

  /** A synthetic order in this test's own database (never in {@code data/}). */
  protected void insertOrder(String tenant, String orderId, String phone, String item, long totalBdt,
      String orderDate, String status, String payment) {
    jdbc.sql("insert into orders (tenant, order_id, phone_e164, item, qty, total_bdt, order_date, status, payment,"
            + " data_quality, import_id, updated_at)"
            + " values (?, ?, ?, ?, 1, ?, cast(? as date), ?, ?, 'CLEAN', (select id from import_run order by ordinal"
            + " limit 1), now()) on conflict do nothing")
        .params(tenant, orderId, phone, item, totalBdt, orderDate, status, payment).update();
  }

  /** An approved refund, as the approval step would leave it, due now. */
  protected UUID insertApprovedRefund(String tenant, String orderId, long amountBdt) {
    return insertRefund(tenant, orderId, amountBdt, "APPROVED", "NONE", null);
  }

  /** A refund row in the given state, as F15 would have written it (policy label {@code <tenant>@v1}). */
  protected UUID insertRefund(String tenant, String orderId, long amountBdt, String state, String evidence,
      String forcedReason) {
    UUID id = UUID.randomUUID();
    boolean decided = !state.equals("PENDING_APPROVAL");
    jdbc.sql("insert into refund (id, tenant, order_id, amount_bdt, reason, evidence, forced_reason, state,"
            + " idempotency_key, requested_event_id, policy_version, decided_by, decided_at, attempts, next_attempt_at,"
            + " created_at, updated_at) values (?, ?, ?, ?, 'DAMAGED', ?, ?, ?, ?, 'test', ?, ?, ?, 0, ?, ?, ?)")
        .params(id, tenant, orderId, amountBdt, evidence, forcedReason, state, "refund:" + tenant + ":" + orderId,
            tenant + "@v1", decided ? "test" : null, decided ? ts(clockNow()) : null,
            state.equals("APPROVED") ? ts(clockNow()) : null, ts(clockNow()), ts(clockNow()))
        .update();
    return id;
  }

  /** Makes a refund's next attempt due now (the tests' clock does not move on its own). */
  protected void makeDue(UUID refundId) {
    jdbc.sql("update refund set next_attempt_at = ? where id = ?").params(ts(clockNow()), refundId).update();
  }

  /** Expires a refund's sending lease, as after a crash. */
  protected void expireLease(UUID refundId) {
    jdbc.sql("update refund set lease_until = ? where id = ?")
        .params(ts(clockNow().minus(Duration.ofMinutes(5))), refundId).update();
  }

  protected abstract Instant clockNow();

  protected static java.time.OffsetDateTime ts(Instant at) {
    return java.time.OffsetDateTime.ofInstant(at, java.time.ZoneOffset.UTC);
  }

  protected static void await(Duration max, BooleanSupplier done, String what) {
    long deadline = System.nanoTime() + max.toNanos();
    while (!done.getAsBoolean()) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError("timed out waiting for: " + what);
      }
      try {
        Thread.sleep(200);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new AssertionError(e);
      }
    }
  }

  protected JsonNode read(String body) {
    try {
      return json.readTree(body);
    } catch (Exception ex) {
      throw new IllegalStateException(ex);
    }
  }

  protected static String quoted(String s) {
    return s == null ? "null" : "\"" + s + "\"";
  }
}
