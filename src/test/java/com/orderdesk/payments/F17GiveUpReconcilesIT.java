package com.orderdesk.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static com.orderdesk.payments.F17RefundOutboxWorkerIT.list;
import static com.orderdesk.payments.F17RefundOutboxWorkerIT.paid;
import static com.orderdesk.payments.F17RefundOutboxWorkerIT.posts;
import static com.orderdesk.payments.F17RefundOutboxWorkerIT.refundCall;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.StubbedPaymentsTest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Code review U7 #1, #3, #4 (U6 outbox): the last attempt reconciles before FAILED, an unknown
 * outcome is never FAILED or sent again, an unusable GET /refunds is not "no refund", and a round
 * claims only what runs at once. max-attempts is 3 in this base. Orders: greenleaf ORD-9171001..9171009.
 */
class F17GiveUpReconcilesIT extends StubbedPaymentsTest {

  @Autowired RefundOutboxWorker worker;

  private UUID approved(String orderId, String phone) {
    insertOrder("greenleaf", orderId, phone, "Honey 500g", 650,
        LocalDate.ofInstant(clockNow(), ZoneId.of("Asia/Dhaka")).toString(), "DELIVERED", "COD");
    return insertApprovedRefund("greenleaf", orderId, 650);
  }

  private String openHandover(String tenant, String phone) {
    return jdbc.sql("select reason from handover where tenant = ? and from_e164 = ? and status = 'OPEN'")
        .params(tenant, phone).query(String.class).optional().orElse(null);
  }

  private void rounds(UUID id, int n) {
    for (int i = 0; i < n; i++) {
      worker.runOnce();
      makeDue(id);
    }
  }

  @Test
  void theLastAttemptTimesOutButTheProviderPaid_itSucceedsInsteadOfFailing() {
    UUID id = approved("ORD-9171001", "+8801799171001");
    // Every POST times out (read timeout 1 s); the provider only shows the refund at the third look.
    ModelStubs.SERVER.stubFor(refundCall("ORD-9171001").willReturn(aResponse().withStatus(200).withFixedDelay(2500)));
    ModelStubs.SERVER.stubFor(list("greenleaf", "ORD-9171001").inScenario("u7-1").whenScenarioStateIs(STARTED)
        .willSetStateTo("second").willReturn(okJson("{\"refunds\":[]}")));
    ModelStubs.SERVER.stubFor(list("greenleaf", "ORD-9171001").inScenario("u7-1").whenScenarioStateIs("second")
        .willSetStateTo("paid").willReturn(okJson("{\"refunds\":[]}")));
    ModelStubs.SERVER.stubFor(list("greenleaf", "ORD-9171001").inScenario("u7-1").whenScenarioStateIs("paid")
        .willReturn(okJson("{\"refunds\":[" + paid("greenleaf", "ORD-9171001", 650, "prov-9171001") + "]}")));

    rounds(id, 3);

    assertThat(state(id)).isEqualTo("SUCCEEDED");
    assertThat(refund("greenleaf", "ORD-9171001").get("provider_refund_id")).isEqualTo("prov-9171001");
    assertThat(audits("greenleaf", "refund.failed", id.toString())).isEmpty();
    assertThat(audits("greenleaf", "refund.reconciled", id.toString())).hasSize(1);
    assertThat(openHandover("greenleaf", "+8801799171001")).isNull();
    assertThat(outbound("greenleaf", id)).noneMatch(m -> "REFUND_DELAYED".equals(m.get("cause")));
    ModelStubs.SERVER.verify(3, posts("ORD-9171001"));
  }

  @Test
  void theProviderCannotSayAfterAPossibleSend_theRefundWaitsForAReconcileAndIsNeverSentAgain() {
    UUID id = approved("ORD-9171002", "+8801799171002");
    ModelStubs.SERVER.stubFor(refundCall("ORD-9171002").willReturn(aResponse().withStatus(500)));
    ModelStubs.SERVER.stubFor(list("greenleaf", "ORD-9171002").willReturn(aResponse().withStatus(500)));

    rounds(id, 3); // POST 500 (may have reached it), then two failed reconciles

    assertThat(state(id)).isEqualTo("APPROVED");
    assertThat(audits("greenleaf", "refund.outcome_unknown", id.toString())).hasSize(1);
    assertThat(audits("greenleaf", "refund.failed", id.toString())).isEmpty();
    assertThat(openHandover("greenleaf", "+8801799171002")).isNull();
    ModelStubs.SERVER.verify(1, posts("ORD-9171002"));

    // The provider answers again: nothing there, so now it is FAILED, still without a new POST.
    ModelStubs.SERVER.stubFor(list("greenleaf", "ORD-9171002").willReturn(okJson("{\"refunds\":[]}")));
    rounds(id, 1);

    assertThat(state(id)).isEqualTo("FAILED");
    assertThat(openHandover("greenleaf", "+8801799171002")).isEqualTo("PAYMENT_FAILED");
    ModelStubs.SERVER.verify(1, posts("ORD-9171002"));
  }

  @Test
  void anUnusableRefundsAnswerIsAFailedReconcileNotAMissingRefund() {
    UUID id = approved("ORD-9171003", "+8801799171003");
    ModelStubs.SERVER.stubFor(refundCall("ORD-9171003").willReturn(aResponse().withStatus(500)));
    ModelStubs.SERVER.stubFor(list("greenleaf", "ORD-9171003").willReturn(okJson("{\"error\":\"maintenance\"}")));

    rounds(id, 2);

    assertThat(state(id)).isEqualTo("APPROVED");
    assertThat((String) refund("greenleaf", "ORD-9171003").get("last_error")).contains("no refunds list");
    ModelStubs.SERVER.verify(1, posts("ORD-9171003"));
  }

  @Test
  void aRoundClaimsOnlyAsManyRefundsAsRunAtOnce() {
    // concurrency 4, batch-size 10 (defaults): six due refunds, four claimed.
    for (int i = 4; i <= 9; i++) {
      approved("ORD-917100" + i, "+880179917100" + i);
      ModelStubs.SERVER.stubFor(refundCall("ORD-917100" + i).willReturn(aResponse().withStatus(500)));
    }

    assertThat(worker.runOnce()).isEqualTo(4);
  }
}
