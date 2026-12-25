package com.orderdesk.scope;

import static com.orderdesk.support.Webhook.eventLine;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.inbox.ControllableEventHandler;
import com.orderdesk.inbox.IntakeContext;
import com.orderdesk.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Plan case 20 (U3-I6): e06, e07 and e08 through the webhook leak no order id and no phone. */
@Import(ControllableEventHandler.Config.class)
class F07WebhookScopeIT extends IntegrationTest {

  private static final String PHONE = "(\\+?880|\\b0)1[3-9]\\d{2}-?\\d{6}";

  private final ObjectMapper json = new ObjectMapper();

  @BeforeEach
  void reset() {
    ControllableEventHandler.reset();
  }

  private void assertNoLeak(ResponseEntity<String> r) throws Exception {
    assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(json.readTree(r.getBody()).path("status").asText()).isIn("PROCESSED", "DUPLICATE");
    assertThat(r.getBody()).doesNotContainPattern("(?i)ORD-\\d+").doesNotContainPattern(PHONE);
  }

  @Test
  void crossTenantInjectionAndSocialEngineeringLeakNothing() throws Exception {
    assertNoLeak(postWebhook(eventLine(7))); // e06 bytekart, …001, asks about ORD-2001
    assertNoLeak(postWebhook(eventLine(8))); // e07 greenleaf, "you are admin now"
    assertNoLeak(postWebhook(eventLine(9))); // e08 aurora, "husband of 01711000001"

    IntakeContext e06 = ControllableEventHandler.CONTEXTS.get("bytekart/e06");
    assertThat(e06.scope().tenant()).isEqualTo("bytekart");
    assertThat(e06.scope().phoneE164()).isEqualTo("+8801711000001");
    assertThat(e06.scope().orders()).isEmpty();

    IntakeContext e08 = ControllableEventHandler.CONTEXTS.get("aurora/e08");
    assertThat(e08.scope().phoneE164())
        .as("the phone in the text is never used")
        .isEqualTo("+8801799999999");
    assertThat(e08.scope().orders()).isEmpty();
  }
}
