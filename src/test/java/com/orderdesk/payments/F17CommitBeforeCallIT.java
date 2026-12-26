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
      seen.set(jdbc.sql("select state, attempts, lease_token is not null as leased, lease_until > now() as live"
          + " from refund where id = ?").param(id).query().singleRow());
      return call.callRealMethod();
    }).when(payments).send(anyString(), anyString(), anyString(), anyLong());

    worker.runOnce();

    assertThat(seen.get()).as("the provider was called").isNotNull();
    assertThat(seen.get().get("state")).isEqualTo("SENDING");
    assertThat(seen.get().get("attempts")).isEqualTo(1);
    assertThat(seen.get().get("leased")).isEqualTo(true);
    assertThat(state(id)).isEqualTo("SUCCEEDED");
  }
}
