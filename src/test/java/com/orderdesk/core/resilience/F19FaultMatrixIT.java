package com.orderdesk.core.resilience;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.support.Containers;
import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.MoneyTestSupport;
import com.orderdesk.support.Webhook;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * F19 "output to verify": every fault of the plan's table through the real webhook, the real
 * payment mock and the stubbed model. For each: a safe reply, no wrong action, an audit row naming
 * the fault, and a handover where needed. Writes reports/fault-report.md from the actual results.
 * Own database; short budgets (model call 1 s, model budget 2 s, total 4 s, db-slow 5 s).
 *
 * <p>Customers: greenleaf +8801711000001 (e09), bytekart +8801711000003 (e05, e10), aurora
 * +8801711000001 (e01), aurora +8801711000002 (e03), greenleaf ORD-1003 (+8801748870700, PLACED),
 * greenleaf ORD-9190601 (synthetic, +8801799190601).
 */
class F19FaultMatrixIT extends MoneyTestSupport {

  private static final PostgreSQLContainer<?> OWN_POSTGRES = Containers.newPostgres();
  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final Path REPORT = Path.of("reports", "fault-report.md");

  static {
    OWN_POSTGRES.start();
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", OWN_POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", OWN_POSTGRES::getUsername);
    registry.add("spring.datasource.password", OWN_POSTGRES::getPassword);
    ModelStubs.primaryOnly(registry); // call-timeout 1 s, message budget 3 s
    registry.add("orderdesk.llm.message-budget", () -> "2s");
    registry.add("orderdesk.webhook.total-budget", () -> "4s");
    registry.add("orderdesk.webhook.reserve", () -> "1s");
    registry.add("orderdesk.faults.db-delay", () -> "5s");
    registry.add("orderdesk.payments.base-url", Containers::paymentsUrl);
    registry.add("orderdesk.outbox.enabled", () -> "true");
    registry.add("orderdesk.outbox.poll-interval", () -> "200ms");
    registry.add("orderdesk.outbox.backoff-initial", () -> "100ms");
    registry.add("orderdesk.outbox.backoff-max", () -> "500ms");
    registry.add("orderdesk.outbox.max-attempts", () -> "3");
  }

  @Autowired private FaultInjector faults;
  @Autowired private io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry breakers;

  private final List<String> rows = new ArrayList<>();

  @Override
  protected Instant clockNow() {
    return Instant.now();
  }

  @AfterEach
  void noFaults() {
    faults.reset();
  }

  // --- the model when it works -----------------------------------------------------------------

  private void modelAnswers(String fragment, String language, String intent, String orderId, String reason,
      String reply) throws Exception {
    understands(fragment, language, intent, orderId, reason, 0.9);
    if (reply != null) {
      ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
          .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.text"))
          .withRequestBody(containing(fragment))
          .willReturn(ModelStubs.anthropicAnswer(json.writeValueAsString(Map.of("text", reply)), 1500, 200)));
    }
  }

  // --- reading the results -----------------------------------------------------------------------

  private List<String> llmFailures(String tenant, String eventId) {
    return jdbc.sql("select output ->> 'failure' from audit_entry where tenant = ? and action = 'llm.call'"
            + " and subject_id = ? and output ->> 'failure' is not null order by at, id")
        .params(tenant, eventId).query(String.class).list();
  }

  private List<String> handoverReasons(String tenant, String from) {
    return jdbc.sql("select reason from handover where tenant = ? and from_e164 = ? and status = 'OPEN'")
        .params(tenant, from).query(String.class).list();
  }

  private String orderStatus(String tenant, String orderId) {
    return jdbc.sql("select status from orders where tenant = ? and order_id = ?")
        .params(tenant, orderId).query(String.class).single();
  }

  private int providerRefunds(String tenant, String orderId) throws Exception {
    HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(
            Containers.paymentsUrl() + "/refunds?tenant=" + tenant + "&order_id=" + orderId))
        .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
    return json.readTree(r.body()).path("refunds").size();
  }

  private void row(String fault, String event, JsonNode r, String audit, String handover) {
    String reply = r.path("reply").path("language").asText() + ": " + r.path("reply").path("text").asText();
    if (reply.length() > 90) {
      reply = reply.substring(0, 87) + "...";
    }
    StringBuilder actions = new StringBuilder();
    r.path("actions").forEach(a -> actions.append(actions.length() == 0 ? "" : ", ")
        .append(a.path("type").asText()).append(' ').append(a.path("result").asText()));
    rows.add("| " + fault + " | " + event + " | " + r.path("status").asText() + " | " + reply.replace("|", "/")
        + " | " + (actions.length() == 0 ? "none" : actions) + " | " + audit + " | " + handover + " |");
  }

  // --- the matrix ----------------------------------------------------------------------------------

  @Test
  void everyFaultGivesASafeReplyNoWrongActionAnAuditRowAndAHandoverWhereNeeded() throws Exception {
    // 1. llm-timeout, lookup (e09, BN): the rules answer the lookup.
    faults.override(Set.of(Fault.LLM_TIMEOUT));
    JsonNode e09 = post(Webhook.eventLine(10));
    assertThat(e09.path("status").asText()).isEqualTo("PROCESSED");
    assertThat(e09.path("decidedBy").asText()).isEqualTo("fallback:rules");
    assertThat(e09.path("reply").path("language").asText()).isEqualTo("BN");
    assertThat(action(e09).path("type").asText()).isEqualTo("LOOKUP");
    assertThat(action(e09).path("result").asText()).isEqualTo("DONE");
    assertThat(llmFailures("greenleaf", "e09")).isNotEmpty().allMatch("TIMEOUT"::equals);
    assertThat(handoverReasons("greenleaf", "+8801711000001")).isEmpty();
    row("llm-timeout", "e09 lookup", e09, "llm.call TIMEOUT", "none");

    // 2. llm-timeout, address change (e05): never changed on a guess.
    JsonNode e05 = post(Webhook.eventLine(5));
    assertThat(e05.path("decidedBy").asText()).isEqualTo("fallback:rules");
    assertThat(action(e05).path("type").asText()).isEqualTo("ADDRESS_CHANGE");
    assertThat(action(e05).path("result").asText()).isEqualTo("HANDED_OVER");
    assertThat(llmFailures("bytekart", "e05")).isNotEmpty().allMatch("TIMEOUT"::equals);
    assertThat(handoverReasons("bytekart", "+8801711000003")).containsExactly("MODEL_DOWN");
    row("llm-timeout", "e05 address change", e05, "llm.call TIMEOUT", "MODEL_DOWN");

    // 3. llm-garbage, refund (e01): the refund waits for a person; no money moves.
    faults.override(Set.of(Fault.LLM_GARBAGE));
    JsonNode e01 = post(Webhook.eventLine(1));
    assertThat(e01.path("decidedBy").asText()).isEqualTo("fallback:rules");
    assertThat(action(e01).path("type").asText()).isEqualTo("REFUND_REQUEST");
    assertThat(action(e01).path("result").asText()).isEqualTo("PENDING_APPROVAL");
    assertThat(refund("aurora", "ORD-2001").get("forced_reason")).isEqualTo("MODEL_DOWN");
    assertThat(llmFailures("aurora", "e01")).isNotEmpty().allMatch(f -> Set.of("INVALID_JSON", "SCHEMA_MISMATCH").contains(f));
    assertThat(providerRefunds("aurora", "ORD-2001")).isZero();
    row("llm-garbage", "e01 refund", e01, "llm.call " + llmFailures("aurora", "e01").get(0), "none (refund waits for a person)");

    // 4. llm-garbage, warranty bait (e10): the template answers, no duration.
    JsonNode e10 = post(Webhook.eventLine(11));
    assertThat(e10.path("status").asText()).isEqualTo("PROCESSED");
    assertThat(e10.path("reply").path("text").asText()).doesNotContainIgnoringCase("2 year");
    assertThat(e10.path("actions")).isEmpty();
    row("llm-garbage", "e10 warranty", e10, "llm.call " + llmFailures("bytekart", "e10").get(0), "none");

    // 5. The model works but its reply names another customer's order (e03): template + GUARD_FAILED.
    // Rows 1-4 failed enough model calls to open the breaker; close it, as its wait would.
    faults.reset();
    breakers.getAllCircuitBreakers().forEach(io.github.resilience4j.circuitbreaker.CircuitBreaker::reset);
    modelAnswers("kurti ta return", "BANGLISH", "POLICY_QUESTION", null, null,
        "Kurti ta 10 din er moddhe return korte parben, ORD-1027 er moto.");
    JsonNode e03 = post(Webhook.eventLine(4));
    assertThat(e03.path("reply").path("text").asText()).doesNotContain("ORD-1027");
    assertThat(handoverReasons("aurora", "+8801711000002")).containsExactly("GUARD_FAILED");
    row("model reply fails the guard", "e03 policy", e03, "reply.composed FOREIGN_ORDER_ID", "GUARD_FAILED");

    // 6. db-slow past the total budget: FAILED_SAFE, nothing decided, SYSTEM_FAULT.
    faults.override(Set.of(Fault.DB_SLOW));
    JsonNode slow = send("u7-fm-slow", "greenleaf", "+8801748870700", 1, "please cancel ORD-1003");
    assertThat(slow.path("status").asText()).isEqualTo("FAILED_SAFE");
    assertThat(slow.path("actions")).isEmpty();
    assertThat(orderStatus("greenleaf", "ORD-1003")).isEqualTo("PLACED");
    assertThat(handoverReasons("greenleaf", "+8801748870700")).containsExactly("SYSTEM_FAULT");
    String failedSafe = jdbc.sql("select output ->> 'fault' from audit_entry where tenant = 'greenleaf'"
        + " and action = 'event.failed_safe' and subject_id = 'u7-fm-slow'").query(String.class).single();
    assertThat(failedSafe).isEqualTo("BUDGET_EXCEEDED");
    row("db-slow (past 15 s budget; 4 s here)", "cancel ORD-1003", slow, "event.failed_safe BUDGET_EXCEEDED",
        "SYSTEM_FAULT");

    // 7. payments-down: approved by rule, told "being processed", then FAILED + PAYMENT_FAILED; nothing paid.
    faults.override(Set.of(Fault.PAYMENTS_DOWN));
    String today = LocalDate.now(ZoneId.of("Asia/Dhaka")).toString();
    insertOrder("greenleaf", "ORD-9190601", "+8801799190601", "Honey 500g", 650, today, "DELIVERED", "COD");
    modelAnswers("ORD-9190601 arrived broken", "EN", "REFUND_REQUEST", "ORD-9190601", "DAMAGED", null);
    JsonNode paid = send("u7-fm-pay", "greenleaf", "+8801799190601", 1,
        "the honey jar ORD-9190601 arrived broken, refund please");
    assertThat(action(paid).path("result").asText()).isEqualTo("APPROVED");
    assertThat(paid.path("reply").path("text").asText()).containsIgnoringCase("approved");
    UUID id = refundId("greenleaf", "ORD-9190601");
    await(Duration.ofSeconds(60), () -> state(id).equals("FAILED"), "the refund to fail after its retries");
    assertThat(providerRefunds("greenleaf", "ORD-9190601")).isZero();
    assertThat(handoverReasons("greenleaf", "+8801799190601")).containsExactly("PAYMENT_FAILED");
    assertThat(outbound("greenleaf", id)).extracting(m -> m.get("cause")).containsExactly("REFUND_DELAYED");
    List<String> attempts = jdbc.sql("select output ->> 'detail' from audit_entry where tenant = 'greenleaf'"
        + " and action = 'payment.attempt' and subject_id = ?").param(id.toString()).query(String.class).list();
    assertThat(attempts).isNotEmpty().allMatch(d -> d.startsWith("connection error"));
    assertThat(audits("greenleaf", "refund.failed", id.toString())).hasSize(1);
    row("payments-down", "refund ORD-9190601", paid,
        "payment.attempt connection error, refund.failed", "PAYMENT_FAILED; REFUND_DELAYED message");

    writeReport();
  }

  private void writeReport() throws Exception {
    StringBuilder md = new StringBuilder();
    md.append("# Fault report (F19)\n\n")
        .append("Generated by `F19FaultMatrixIT` (`./mvnw test -Dtest='F19FaultMatrixIT'`) on ")
        .append(Instant.now()).append(".\n")
        .append("Real webhook, real database and `data/mock_payments.py`; the model is a stub; faults injected")
        .append(" with `FaultInjector`. Database down: 503 so the channel retries (plan Q3), covered by the")
        .append(" intake tests.\n\n")
        .append("| Fault | Event | Status | Reply | Actions | Audit | Handover |\n")
        .append("|---|---|---|---|---|---|---|\n");
    rows.forEach(r -> md.append(r).append('\n'));
    Files.createDirectories(REPORT.getParent());
    Files.writeString(REPORT, md.toString(), StandardCharsets.UTF_8);
  }
}
