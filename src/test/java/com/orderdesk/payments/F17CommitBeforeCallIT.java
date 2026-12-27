package com.orderdesk.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.StubbedPaymentsTest;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Invariant 4 / U6-I2: the SENDING state, the lease and the attempt count are committed (visible
 * from another connection) before the provider is called. Order: greenleaf ORD-1002.
 */
class F17CommitBeforeCallIT extends StubbedPaymentsTest {

  @MockitoSpyBean PaymentsClient payments;
  @Autowired RefundOutboxWorker worker;

  @Test
  void theRowIsSendingAndCommittedWhenTheProviderIsCalled() {
    UUID id = insertApprovedRefund("greenleaf", "ORD-1002", 1020);
    ModelStubs.SERVER.stubFor(F17RefundOutboxWorkerIT.refundCall("ORD-1002")
        .willReturn(okJson(F17RefundOutboxWorkerIT.paid("greenleaf", "ORD-1002", 1020, "prov-1002"))));
    AtomicReference<Map<String, Object>> seen = new AtomicReference<>();
    doAnswer(call -> {
      // Only this refund's call: the worker also sends any other due refund left in the shared
      // database, and that call would see this refund already SUCCEEDED (flaky before U7).
      if (!"greenleaf".equals(call.getArgument(1)) || !"ORD-1002".equals(call.getArgument(2))) {
        return call.callRealMethod();
      }
      seen.set(jdbc.sql("select state, attempts, lease_token is not null as leased, lease_until > now() as live"
          + " from refund where id = ?").param(id).query().singleRow());
      return call.callRealMethod();
    }).when(payments).send(anyString(), anyString(), anyString(), anyLong());

    // A round claims at most outbox.concurrency refunds (code review U7 #3); refunds other tests left
    // due in the shared database may come first, so run rounds until this one was sent.
    for (int i = 0; i < 10 && seen.get() == null; i++) {
      worker.runOnce();
    }

    assertThat(seen.get()).as("the provider was called").isNotNull();
    assertThat(seen.get().get("state")).isEqualTo("SENDING");
    assertThat(seen.get().get("attempts")).isEqualTo(1);
    assertThat(seen.get().get("leased")).isEqualTo(true);
    assertThat(state(id)).isEqualTo("SUCCEEDED");
  }
}
