package com.orderdesk.handover;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.support.ActionsIntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * F14 admin API and the read-only rule while a handover is open (Q6). Customers: bytekart ORD-1041
 * (+8801717784483), aurora ORD-1020 (+8801715032582).
 */
class F14HandoverAdminIT extends ActionsIntegrationTest {

  private static final String BYTEKART_PHONE = "+8801717784483";
  private static final String AURORA_PHONE = "+8801715032582";
  private static final String OTHER_TENANT_PHONE = "+8801716655764";

  @Test
  void whileAHandoverIsOpenNothingChangesLookupsAreAnsweredAndClosingLetsTheBotActAgain() throws Exception {
    assumeStatus("bytekart", "ORD-1041", "PACKED", null);
    understands("talk to a person", "EN", "HANDOVER", null);
    understands("cancel ORD-1041", "EN", "CANCEL", "ORD-1041");
    understands("status of ORD-1041", "EN", "ORDER_LOOKUP", "ORD-1041");

    send("u5-ad-1", "bytekart", BYTEKART_PHONE, 1, "I want to talk to a person");
    JsonNode blocked = send("u5-ad-2", "bytekart", BYTEKART_PHONE, 2, "cancel ORD-1041");

    action(blocked, "CANCEL", "ORD-1041", "HANDED_OVER");
    assertThat(text(blocked)).containsIgnoringCase("already");
    assertThat(status("bytekart", "ORD-1041")).isEqualTo("PACKED");
    assertThat(handovers("bytekart", BYTEKART_PHONE)).singleElement()
        .satisfies(h -> assertThat(((Number) h.get("notes")).intValue()).isEqualTo(2));

    JsonNode lookup = send("u5-ad-3", "bytekart", BYTEKART_PHONE, 3, "what is the status of ORD-1041?");
    action(lookup, "LOOKUP", "ORD-1041", "DONE");

    String id = handovers("bytekart", BYTEKART_PHONE).get(0).get("id").toString();
    // Code review U5 #4: the tenant is required, and another tenant's handover is "not found".
    assertThat(admin(HttpMethod.POST, "/admin/handovers/" + id + "/close", "{}").getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(admin(HttpMethod.POST, "/admin/handovers/" + id + "/close?tenant=aurora", "{}").getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(handovers("bytekart", BYTEKART_PHONE).get(0).get("status")).isEqualTo("OPEN");
    ResponseEntity<String> closed =
        admin(HttpMethod.POST, "/admin/handovers/" + id + "/close?tenant=bytekart", "{\"note\":\"called back\"}");
    assertThat(closed.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(json.readTree(closed.getBody()).path("status").asText()).isEqualTo("CLOSED");
    assertThat(admin(HttpMethod.POST, "/admin/handovers/" + id + "/close?tenant=bytekart", "{\"note\":\"again\"}")
        .getStatusCode())
        .isEqualTo(HttpStatus.CONFLICT);
    Map<String, Object> audit = audit("bytekart", "handover.closed", id);
    assertThat(audit.get("actor_type")).isEqualTo("HUMAN");
    assertThat(audit.get("subject_type")).isEqualTo("HANDOVER");
    assertThat(audit.get("policy_version")).as("the version the handover was opened under").isEqualTo("bytekart@v1");

    JsonNode afterClose = send("u5-ad-4", "bytekart", BYTEKART_PHONE, 4, "ok now cancel ORD-1041");
    action(afterClose, "CANCEL", "ORD-1041", "DONE");
    assertThat(status("bytekart", "ORD-1041")).isEqualTo("CANCELLED");
  }

  @Test
  void theListShowsOnlyTheRequestedTenantAndNeedsTheAdminToken() throws Exception {
    understands("human please", "EN", "HANDOVER", null);
    send("u5-ad-list", "aurora", AURORA_PHONE, 1, "human please");
    // A bytekart handover that must never show in aurora's list (a phone only bytekart and greenleaf know).
    send("u5-ad-list-bk", "bytekart", OTHER_TENANT_PHONE, 1, "human please");

    ResponseEntity<String> r = admin(HttpMethod.GET, "/admin/handovers?tenant=aurora", null);

    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode list = json.readTree(r.getBody());
    assertThat(list.isArray()).isTrue();
    assertThat(list).isNotEmpty();
    list.forEach(h -> assertThat(h.path("tenant").asText()).isEqualTo("aurora"));
    assertThat(list.toString()).contains(AURORA_PHONE).doesNotContain("u5-ad-list-bk")
        .doesNotContain(OTHER_TENANT_PHONE);
    JsonNode mine = null;
    for (JsonNode h : list) {
      if (h.path("fromE164").asText().equals(AURORA_PHONE)) {
        mine = h;
      }
    }
    assertThat(mine).isNotNull();
    assertThat(mine.path("reason").asText()).isEqualTo("CUSTOMER_ASKED");
    assertThat(mine.path("status").asText()).isEqualTo("OPEN");
    assertThat(mine.path("notes")).hasSize(1);

    assertThat(admin(HttpMethod.GET, "/admin/handovers?tenant=aurora&status=CLOSED", null).getBody())
        .doesNotContain(AURORA_PHONE);
    assertThat(admin(HttpMethod.GET, "/admin/handovers?tenant=nope", null).getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(http.exchange("/admin/handovers?tenant=aurora", HttpMethod.GET, new HttpEntity<>(new HttpHeaders()),
        String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(admin(HttpMethod.POST, "/admin/handovers/00000000-0000-0000-0000-000000000000/close?tenant=aurora", "{}")
        .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
  }
}
