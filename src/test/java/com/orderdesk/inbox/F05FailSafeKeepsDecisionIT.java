package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.agent.ReplyComposer;
import com.orderdesk.support.ActionsIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Code review U5 #1: when composing fails after the decision (and its order change) committed, the
 * stored response still names the action and is replayed for duplicates. Customer: bytekart
 * ORD-1035 (+8801768202938).
 */
class F05FailSafeKeepsDecisionIT extends ActionsIntegrationTest {

  private static final String PHONE = "+8801768202938";

  @MockitoSpyBean ReplyComposer composer;

  @Test
  void aCrashAfterACommittedCancelStillReportsTheCancel() {
    assumeStatus("bytekart", "ORD-1035", "PACKED", "COD");
    understands("cancel ORD-1035", "EN", "CANCEL", "ORD-1035");
    doThrow(new IllegalStateException("compose broke"))
        .when(composer)
        .compose(argThat(e -> e != null && e.eventId().equals("u5-fs-1")), any(), any(), any());

    String body = event("u5-fs-1", "bytekart", PHONE, 1, "cancel ORD-1035");
    JsonNode first = post(body);

    assertThat(status("bytekart", "ORD-1035")).isEqualTo("CANCELLED");
    assertThat(first.path("status").asText()).isEqualTo("PROCESSED");
    action(first, "CANCEL", "ORD-1035", "DONE");
    assertThat(text(first)).contains("ORD-1035").containsIgnoringCase("cancelled");
    assertThat(audit("bytekart", "event.failed_safe", "u5-fs-1").get("output").toString())
        .contains("\"fromDecision\": true");

    JsonNode again = post(body);
    assertThat(again.path("status").asText()).isEqualTo("DUPLICATE");
    action(again, "CANCEL", "ORD-1035", "DONE");
  }
}
