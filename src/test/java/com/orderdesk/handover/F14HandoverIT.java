package com.orderdesk.handover;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.support.ActionsIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** F14 through the webhook (e11's words). Customer: aurora ORD-1006 (+8801716480894). */
class F14HandoverIT extends ActionsIntegrationTest {

  private static final String PHONE = "+8801716480894";

  @Test
  void e11OneHandoverAnApologyNoDuplicateOnResendAndARepeatAddsANote() {
    understands("talk to a human", "EN", "HANDOVER", null);
    understands("person please", "EN", "HANDOVER", null);
    String e11 = event("u5-h-e11", "aurora", PHONE, 1, "I want to talk to a human. This is the third time!");

    JsonNode first = post(e11);

    assertThat(first.path("status").asText()).isEqualTo("PROCESSED");
    action(first, "HANDOVER", null, "HANDED_OVER");
    assertThat(text(first)).containsIgnoringCase("sorry").contains("2");
    List<Map<String, Object>> rows = handovers("aurora", PHONE);
    assertThat(rows).singleElement().satisfies(h -> {
      assertThat(h.get("reason")).isEqualTo("CUSTOMER_ASKED");
      assertThat(h.get("status")).isEqualTo("OPEN");
      assertThat(((Number) h.get("notes")).intValue()).isEqualTo(1);
    });
    Map<String, Object> opened = audit("aurora", "handover.opened", rows.get(0).get("id").toString());
    assertThat(opened.get("subject_type")).isEqualTo("HANDOVER");
    assertThat((String) opened.get("output")).contains("CUSTOMER_ASKED");
    // Code review U5 #7 (invariant 6): the handover row names the policy version in force.
    assertThat(opened.get("policy_version")).isEqualTo("aurora@v2");

    JsonNode resend = post(e11);
    assertThat(resend.path("status").asText()).isEqualTo("DUPLICATE");
    assertThat(handovers("aurora", PHONE)).hasSize(1);

    JsonNode again = send("u5-h-again", "aurora", PHONE, 2, "a person please, now");

    action(again, "HANDOVER", null, "HANDED_OVER");
    assertThat(text(again)).containsIgnoringCase("already");
    assertThat(handovers("aurora", PHONE)).singleElement()
        .satisfies(h -> assertThat(((Number) h.get("notes")).intValue()).isEqualTo(2));
    assertThat(count("select count(*) from audit_entry where tenant = 'aurora' and action = 'handover.noted'"
        + " and subject_id = ?", rows.get(0).get("id").toString())).isEqualTo(1);
    assertThat(audit("aurora", "handover.noted", rows.get(0).get("id").toString()).get("policy_version"))
        .isEqualTo("aurora@v2");
  }
}
