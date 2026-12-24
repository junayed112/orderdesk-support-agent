package com.orderdesk.audit;

import static com.orderdesk.audit.AuditTestData.modelReply;
import static com.orderdesk.audit.AuditTestData.orderDecision;
import static com.orderdesk.audit.AuditTestData.uniqueAction;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.core.web.TraceIdFilter;
import com.orderdesk.support.FixedClockConfig;
import com.orderdesk.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;

/** Plan cases 8, 9 and 10: record, read back, tenant isolation, filters. */
class F04AuditIT extends IntegrationTest {

  @Autowired private AuditService audit;
  @Autowired private TransactionTemplate tx;

  private final ObjectMapper json = new ObjectMapper();

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  private AuditEntry recordInTx(AuditDraft draft) {
    return tx.execute(status -> audit.record(draft));
  }

  private List<JsonNode> entries(String query) throws Exception {
    ResponseEntity<String> response = getAsAdmin("/admin/audit?" + query);
    assertThat(response.getStatusCode()).as(response.getBody()).isEqualTo(HttpStatus.OK);
    JsonNode body = json.readTree(response.getBody());
    List<JsonNode> list = new ArrayList<>();
    body.path("entries").forEach(list::add);
    assertThat(body.path("count").asInt()).isEqualTo(list.size());
    return list;
  }

  private static List<JsonNode> withAction(List<JsonNode> entries, String action) {
    return entries.stream().filter(e -> action.equals(e.path("action").asText())).toList();
  }

  @Test
  void recordedDecisionIsReturnedWithActorInputsPolicyVersionTimeAndTrace() throws Exception {
    String action = uniqueAction("refund.approved");
    MDC.put(TraceIdFilter.MDC_KEY, "trace-u1-case8");

    AuditEntry saved = recordInTx(orderDecision("aurora", "ORD-2001", "e01", action));

    assertThat(saved.id()).isNotNull();
    assertThat(saved.at()).isEqualTo(FixedClockConfig.NOW);
    assertThat(saved.traceId()).isEqualTo("trace-u1-case8");

    List<JsonNode> found = withAction(entries("tenant=aurora&orderId=ORD-2001"), action);
    assertThat(found).hasSize(1);
    JsonNode e = found.get(0);
    assertThat(e.path("id").asText()).isEqualTo(saved.id().toString());
    assertThat(e.path("at").asText()).isEqualTo("2026-12-21T04:00:00Z");
    assertThat(e.path("tenant").asText()).isEqualTo("aurora");
    assertThat(e.path("actorType").asText()).isEqualTo("RULE");
    assertThat(e.path("actorId").asText()).isEqualTo("rule:refund-auto-limit");
    assertThat(e.path("subjectType").asText()).isEqualTo("ORDER");
    assertThat(e.path("subjectId").asText()).isEqualTo("ORD-2001");
    assertThat(e.path("inputs").path("eventIds").get(0).asText()).isEqualTo("e01");
    assertThat(e.path("inputs").path("orderIds").get(0).asText()).isEqualTo("ORD-2001");
    assertThat(e.path("output").path("decision").asText()).isEqualTo("approved");
    assertThat(e.path("policyVersion").asText()).isEqualTo("aurora@v2");
    assertThat(e.path("traceId").asText()).isEqualTo("trace-u1-case8");
  }

  @Test
  void modelCostAndLatencyAreStored() throws Exception {
    String action = uniqueAction("reply.sent");

    recordInTx(modelReply("greenleaf", "e09", action));

    List<JsonNode> found = withAction(entries("tenant=greenleaf&eventId=e09"), action);
    assertThat(found).hasSize(1);
    assertThat(found.get(0).path("model").asText()).isEqualTo("claude-haiku-5-5");
    assertThat(found.get(0).path("costUsd").decimalValue()).isEqualByComparingTo("0.000420");
    assertThat(found.get(0).path("latencyMs").asInt()).isEqualTo(850);
  }

  @Test
  void sameOrderIdInAnotherTenantIsNeverReturned() throws Exception {
    // data/events.jsonl: e01 is aurora's ORD-2001 (saree), e04 is bytekart's ORD-2001 (monitor).
    String auroraAction = uniqueAction("refund.requested");
    String bytekartAction = uniqueAction("order.cancel-requested");
    recordInTx(orderDecision("aurora", "ORD-2001", "e01", auroraAction));
    recordInTx(orderDecision("bytekart", "ORD-2001", "e04", bytekartAction));

    ResponseEntity<String> raw = getAsAdmin("/admin/audit?tenant=aurora&orderId=ORD-2001");
    List<JsonNode> aurora = entries("tenant=aurora&orderId=ORD-2001");

    assertThat(aurora).isNotEmpty();
    assertThat(aurora).allSatisfy(e -> assertThat(e.path("tenant").asText()).isEqualTo("aurora"));
    assertThat(withAction(aurora, auroraAction)).hasSize(1);
    assertThat(raw.getBody()).doesNotContain(bytekartAction).doesNotContain("bytekart");
    assertThat(raw.getBody()).doesNotContain("\"e04\"");

    List<JsonNode> bytekart = entries("tenant=bytekart&orderId=ORD-2001");
    assertThat(bytekart).allSatisfy(e -> assertThat(e.path("tenant").asText()).isEqualTo("bytekart"));
    assertThat(withAction(bytekart, auroraAction)).isEmpty();
  }

  @Test
  void eventIdMatchesBySubjectAndByInputs() throws Exception {
    String eventId = "e-" + java.util.UUID.randomUUID();
    String bySubject = uniqueAction("reply.sent");
    String byInputs = uniqueAction("refund.requested");
    String unrelated = uniqueAction("refund.requested");

    recordInTx(modelReply("aurora", eventId, bySubject));
    recordInTx(
        new AuditDraft(
            "aurora", ActorType.RULE, "rule:x", byInputs, SubjectType.ORDER, "ORD-2002",
            Map.of("eventIds", List.of(eventId)), Map.of(), "aurora@v2", null, null, null));
    recordInTx(orderDecision("aurora", "ORD-2002", "e03", unrelated));

    List<JsonNode> found = entries("tenant=aurora&eventId=" + eventId);

    assertThat(found).extracting(e -> e.path("action").asText())
        .contains(bySubject, byInputs)
        .doesNotContain(unrelated);
  }

  @Test
  void refundIdFilterMatchesBySubjectAndByInputs() throws Exception {
    String refundId = "rf-" + java.util.UUID.randomUUID();
    String bySubject = uniqueAction("refund.sent");
    String byInputs = uniqueAction("refund.reconciled");

    recordInTx(
        new AuditDraft(
            "bytekart", ActorType.SYSTEM, "system:outbox", bySubject, SubjectType.REFUND, refundId,
            Map.of(), Map.of(), null, null, null, null));
    recordInTx(
        new AuditDraft(
            "bytekart", ActorType.SYSTEM, "system:reconciler", byInputs, SubjectType.ORDER, "ORD-2001",
            Map.of("refundIds", List.of(refundId)), Map.of(), null, null, null, null));

    assertThat(entries("tenant=bytekart&refundId=" + refundId))
        .extracting(e -> e.path("action").asText())
        .containsExactlyInAnyOrder(bySubject, byInputs);
  }

  @Test
  void timeWindowIsFromInclusiveToExclusive() throws Exception {
    String eventId = "e-" + java.util.UUID.randomUUID();
    String action = uniqueAction("reply.sent");
    recordInTx(modelReply("aurora", eventId, action)); // at = 2026-12-21T04:00:00Z

    String base = "tenant=aurora&eventId=" + eventId;
    assertThat(entries(base + "&from=2026-12-21T04:00:00Z")).hasSize(1);
    assertThat(entries(base + "&to=2026-12-21T04:00:00Z")).isEmpty();
    assertThat(entries(base + "&from=2026-12-21T04:00:01Z")).isEmpty();
    assertThat(entries(base + "&from=2026-12-21T03:59:59Z&to=2026-12-21T04:00:01Z")).hasSize(1);
  }

  @Test
  void limitCapsTheNumberOfEntries() throws Exception {
    String orderId = "ORD-LIMIT-" + java.util.UUID.randomUUID();
    for (int i = 0; i < 3; i++) {
      recordInTx(orderDecision("aurora", orderId, "e01", uniqueAction("refund.requested")));
    }

    assertThat(entries("tenant=aurora&orderId=" + orderId + "&limit=2")).hasSize(2);
    assertThat(entries("tenant=aurora&orderId=" + orderId)).hasSize(3);
  }
}
