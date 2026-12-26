package com.orderdesk.approvals;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.support.StubbedPaymentsTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * F16 API: an approver lists and decides only their own brands' pending refunds. Orders (this
 * base's own database): aurora ORD-2002, ORD-1004, ORD-1007, ORD-1043, ORD-1016; bytekart ORD-1052.
 */
class F16ApprovalApiIT extends StubbedPaymentsTest {

  @Test
  void anApproverSeesTheirBrandsPendingRefundsWithTheFactsToDecide() {
    UUID id = insertRefund("aurora", "ORD-2002", 1450, "PENDING_APPROVAL", "PHOTO_MISSING", "EVIDENCE");

    ResponseEntity<String> r = asApprover("alice", HttpMethod.GET, "/api/approvals?tenant=aurora", null);

    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode item = find(read(r.getBody()), id);
    assertThat(item.path("tenant").asText()).isEqualTo("aurora");
    assertThat(item.path("orderId").asText()).isEqualTo("ORD-2002");
    assertThat(item.path("amountBdt").asLong()).isEqualTo(1450);
    assertThat(item.path("reason").asText()).isEqualTo("DAMAGED");
    assertThat(item.path("evidence").asText()).isEqualTo("PHOTO_MISSING");
    assertThat(item.path("forcedReason").asText()).isEqualTo("EVIDENCE");
    assertThat(item.path("policyVersion").asText()).isEqualTo("aurora@v1");
    assertThat(item.path("item").asText()).isEqualTo("Cotton kurti");
    assertThat(r.getBody()).as("no other brand's refunds").doesNotContain("bytekart");
  }

  @Test
  void approvingMovesTheRefundToTheOutboxAndIsAudited() {
    UUID id = insertRefund("aurora", "ORD-1004", 1450, "PENDING_APPROVAL", "PHOTO_MISSING", "EVIDENCE");

    ResponseEntity<String> r = decide("alice", id, "APPROVE", "photo received on the phone line");

    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
    assertThat(read(r.getBody()).path("state").asText()).isEqualTo("APPROVED");
    assertThat(state(id)).isEqualTo("APPROVED");
    assertThat(refund("aurora", "ORD-1004").get("decided_by")).isEqualTo("human:alice");
    assertThat(audits("aurora", "refund.approved", id.toString())).singleElement().satisfies(a -> {
      assertThat(a.get("actor_type")).isEqualTo("HUMAN");
      assertThat(a.get("actor_id")).isEqualTo("alice");
      assertThat(a.get("subject_type")).isEqualTo("REFUND");
      assertThat((String) a.get("inputs")).contains("photo received on the phone line");
    });
    assertThat(jdbc.sql("select next_attempt_at is not null from refund where id = ?").param(id)
        .query(Boolean.class).single()).as("due for the outbox").isTrue();
  }

  @Test
  void rejectingClosesTheRefundAndTellsTheCustomer() {
    UUID id = insertRefund("aurora", "ORD-1007", 5800, "PENDING_APPROVAL", "NONE", "OVER_LIMIT");

    ResponseEntity<String> r = decide("alice", id, "REJECT", "worn before return");

    assertThat(r.getStatusCode()).as(r.getBody()).isEqualTo(HttpStatus.OK);
    assertThat(state(id)).isEqualTo("REJECTED");
    assertThat(audits("aurora", "refund.rejected", id.toString())).singleElement()
        .satisfies(a -> assertThat(a.get("actor_id")).isEqualTo("alice"));
    List<java.util.Map<String, Object>> sent = outbound("aurora", id);
    assertThat(sent).singleElement().satisfies(m -> {
      assertThat(m.get("cause")).isEqualTo("REFUND_REJECTED");
      assertThat(m.get("to_e164")).isEqualTo("+8801718302983");
      assertThat((String) m.get("text")).contains("ORD-1007").doesNotContain("worn before return");
    });
  }

  @Test
  void aDecidedRefundCannotBeDecidedAgain() {
    UUID id = insertRefund("aurora", "ORD-1043", 2900, "PENDING_APPROVAL", "NONE", "OVER_LIMIT");
    assertThat(decide("alice", id, "APPROVE", "ok").getStatusCode()).isEqualTo(HttpStatus.OK);

    assertThat(decide("alice", id, "REJECT", "changed my mind").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(decide("alice", id, "APPROVE", "again").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(state(id)).isEqualTo("APPROVED");
    assertThat(audits("aurora", "refund.approved", id.toString())).hasSize(1);
    assertThat(audits("aurora", "refund.rejected", id.toString())).isEmpty();
  }

  @Test
  void anotherBrandsRefundIsInvisibleAndUntouchable() {
    UUID id = insertRefund("bytekart", "ORD-1052", 2350, "PENDING_APPROVAL", "NONE", "OVER_LIMIT");

    assertThat(asApprover("alice", HttpMethod.GET, "/api/approvals?tenant=bytekart", null).getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(decide("alice", id, "APPROVE", "not mine").getStatusCode())
        .as("404, so the id does not reveal another brand's refund").isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(decide("alice", UUID.randomUUID(), "APPROVE", "unknown").getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(state(id)).isEqualTo("PENDING_APPROVAL");

    assertThat(asApprover("bob", HttpMethod.GET, "/api/approvals?tenant=bytekart", null).getBody())
        .contains(id.toString());
  }

  @Test
  void noOrWrongCredentialsAndBadInputAreRefused() {
    UUID id = insertRefund("aurora", "ORD-1016", 8700, "PENDING_APPROVAL", "NONE", "OVER_LIMIT");

    assertThat(asApprover(null, HttpMethod.GET, "/api/approvals?tenant=aurora", null).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(http.withBasicAuth("alice", "wrong").getForEntity("/api/approvals?tenant=aurora", String.class)
        .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(http.withBasicAuth("alice", APPROVER_PASSWORD).getForEntity("/admin/audit?tenant=aurora",
        String.class).getStatusCode()).as("an approver is not an admin").isIn(HttpStatus.UNAUTHORIZED,
        HttpStatus.FORBIDDEN);
    assertThat(asApprover("alice", HttpMethod.GET, "/api/approvals", null).getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(decide("alice", id, "MAYBE", "x").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(decide("alice", id, "REJECT", " ").getStatusCode()).as("a reason is required")
        .isEqualTo(HttpStatus.BAD_REQUEST);
  }

  private static JsonNode find(JsonNode list, UUID id) {
    for (JsonNode n : list) {
      if (n.path("refundId").asText().equals(id.toString())) {
        return n;
      }
    }
    throw new AssertionError("refund " + id + " not listed in " + list);
  }
}
