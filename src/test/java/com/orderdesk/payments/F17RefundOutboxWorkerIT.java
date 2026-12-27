package com.orderdesk.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.StubbedPaymentsTest;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * F17 with the provider stubbed (each answer chosen): commit, call with the key, record the result,
 * retry only after reconciling, never retry a 409. The worker is driven by {@code runOnce()}; the
 * test makes a retry due with SQL (the clock does not move). Orders: bytekart ORD-1054, ORD-1055,
 * ORD-1056, ORD-1059, ORD-1025, ORD-1026, ORD-1012, ORD-1017; greenleaf ORD-1051.
 */
class F17RefundOutboxWorkerIT extends StubbedPaymentsTest {

  @Autowired RefundOutboxWorker worker;
  @Autowired CircuitBreakerRegistry breakers;

  @Test
  void aPaidRefundIsRecordedOnceAndTheCustomerIsTold() {
    UUID id = insertApprovedRefund("bytekart", "ORD-1054", 4800);
    ModelStubs.SERVER.stubFor(refundCall("ORD-1054").willReturn(okJson(paid("bytekart", "ORD-1054", 4800, "prov-1054"))));

    worker.runOnce();

    Map<String, Object> r = refund("bytekart", "ORD-1054");
    assertThat(r.get("state")).isEqualTo("SUCCEEDED");
    assertThat(r.get("provider_refund_id")).isEqualTo("prov-1054");
    assertThat(r.get("attempts")).isEqualTo(1);
    ModelStubs.SERVER.verify(1, posts("ORD-1054")
        .withHeader("Idempotency-Key", equalTo("refund:bytekart:ORD-1054"))
        .withRequestBody(equalToJson("{\"tenant\":\"bytekart\",\"order_id\":\"ORD-1054\",\"amount_bdt\":4800}")));
    ModelStubs.SERVER.verify(0, gets("ORD-1054"));
    assertThat(audits("bytekart", "refund.sending", id.toString())).hasSize(1);
    assertThat(audits("bytekart", "payment.attempt", id.toString())).singleElement()
        .satisfies(a -> assertThat((String) a.get("output")).contains("200"));
    assertThat(audits("bytekart", "refund.succeeded", id.toString())).singleElement()
        .satisfies(a -> assertThat(a.get("actor_type")).isEqualTo("SYSTEM"));
    assertThat(outbound("bytekart", id)).singleElement().satisfies(m -> {
      assertThat(m.get("cause")).isEqualTo("REFUND_PAID");
      assertThat(m.get("to_e164")).isEqualTo("+8801766126116");
      assertThat((String) m.get("text")).contains("ORD-1054");
    });

    worker.runOnce();
    ModelStubs.SERVER.verify(1, posts("ORD-1054"));
    assertThat(outbound("bytekart", id)).hasSize(1);
  }

  @Test
  void aFailedCallIsRetriedLaterAndTheRetryFirstAsksWhetherTheMoneyMoved() {
    UUID id = insertApprovedRefund("bytekart", "ORD-1055", 2350);
    ModelStubs.SERVER.stubFor(refundCall("ORD-1055").willReturn(aResponse().withStatus(500)));

    worker.runOnce();

    Map<String, Object> r = refund("bytekart", "ORD-1055");
    assertThat(r.get("state")).isEqualTo("APPROVED");
    assertThat(r.get("attempts")).isEqualTo(1);
    assertThat((String) r.get("last_error")).contains("500");
    assertThat(nextAttempt(id)).isAfter(clockNow());

    worker.runOnce();
    ModelStubs.SERVER.verify(1, posts("ORD-1055"));

    ModelStubs.SERVER.stubFor(list("bytekart", "ORD-1055")
        .willReturn(okJson("{\"refunds\":[" + paid("bytekart", "ORD-1055", 2350, "prov-1055") + "]}")));
    makeDue(id);
    worker.runOnce();

    assertThat(state(id)).isEqualTo("SUCCEEDED");
    assertThat(refund("bytekart", "ORD-1055").get("provider_refund_id")).isEqualTo("prov-1055");
    ModelStubs.SERVER.verify(1, posts("ORD-1055"));
    ModelStubs.SERVER.verify(1, gets("ORD-1055"));
    assertThat(audits("bytekart", "refund.reconciled", id.toString())).hasSize(1);
    assertThat(outbound("bytekart", id)).singleElement().satisfies(m -> assertThat(m.get("cause")).isEqualTo("REFUND_PAID"));
  }

  @Test
  void aRateLimitedCallIsSentAgainWithTheSameKeyWhenTheProviderHasNothing() {
    UUID id = insertApprovedRefund("bytekart", "ORD-1056", 4700);
    ModelStubs.SERVER.stubFor(refundCall("ORD-1056").inScenario("1056").whenScenarioStateIs(Scenario.STARTED)
        .willReturn(aResponse().withStatus(429)).willSetStateTo("second"));
    ModelStubs.SERVER.stubFor(refundCall("ORD-1056").inScenario("1056").whenScenarioStateIs("second")
        .willReturn(okJson(paid("bytekart", "ORD-1056", 4700, "prov-1056"))));
    ModelStubs.SERVER.stubFor(list("bytekart", "ORD-1056").willReturn(okJson("{\"refunds\":[]}")));

    worker.runOnce();
    assertThat(state(id)).isEqualTo("APPROVED");
    makeDue(id);
    worker.runOnce();

    assertThat(state(id)).isEqualTo("SUCCEEDED");
    ModelStubs.SERVER.verify(2, posts("ORD-1056").withHeader("Idempotency-Key", equalTo("refund:bytekart:ORD-1056")));
    ModelStubs.SERVER.verify(1, gets("ORD-1056"));
    assertThat(audits("bytekart", "payment.attempt", id.toString())).hasSize(2);
  }

  @Test
  void aTimeoutIsTreatedAsMaybePaidAndReconciledBeforeAnyResend() {
    UUID id = insertApprovedRefund("bytekart", "ORD-1059", 1600);
    ModelStubs.SERVER.stubFor(refundCall("ORD-1059")
        .willReturn(okJson(paid("bytekart", "ORD-1059", 1600, "prov-1059")).withFixedDelay(2500)));

    worker.runOnce();

    assertThat(state(id)).isEqualTo("APPROVED");
    assertThat((String) refund("bytekart", "ORD-1059").get("last_error")).containsIgnoringCase("timeout");

    ModelStubs.SERVER.stubFor(list("bytekart", "ORD-1059")
        .willReturn(okJson("{\"refunds\":[" + paid("bytekart", "ORD-1059", 1600, "prov-1059") + "]}")));
    makeDue(id);
    worker.runOnce();

    assertThat(state(id)).isEqualTo("SUCCEEDED");
    ModelStubs.SERVER.verify(1, posts("ORD-1059"));
  }

  @Test
  void aConflictFailsAtOnceIsNeverRetriedAndGoesToAPerson() {
    UUID id = insertApprovedRefund("bytekart", "ORD-1025", 3200);
    ModelStubs.SERVER.stubFor(refundCall("ORD-1025")
        .willReturn(aResponse().withStatus(409).withBody("{\"error\":\"key reused with different body\"}")));

    worker.runOnce();
    makeDue(id);
    worker.runOnce();

    Map<String, Object> r = refund("bytekart", "ORD-1025");
    assertThat(r.get("state")).isEqualTo("FAILED");
    assertThat((String) r.get("last_error")).contains("409");
    ModelStubs.SERVER.verify(1, posts("ORD-1025"));
    assertThat(openHandover("bytekart", "+8801718302983")).isEqualTo("PAYMENT_FAILED");
    assertThat(audits("bytekart", "refund.failed", id.toString())).hasSize(1);
    assertThat(outbound("bytekart", id)).singleElement()
        .satisfies(m -> assertThat(m.get("cause")).isEqualTo("REFUND_DELAYED"));
  }

  @Test
  void afterTheLastAttemptTheRefundFailsAndAPersonTakesOver() {
    // max-attempts is 3 in this base.
    UUID id = insertApprovedRefund("bytekart", "ORD-1026", 24500);
    ModelStubs.SERVER.stubFor(refundCall("ORD-1026").willReturn(aResponse().withStatus(500)));
    ModelStubs.SERVER.stubFor(list("bytekart", "ORD-1026").willReturn(okJson("{\"refunds\":[]}")));

    for (int i = 0; i < 5; i++) {
      worker.runOnce();
      makeDue(id);
    }

    Map<String, Object> r = refund("bytekart", "ORD-1026");
    assertThat(r.get("state")).isEqualTo("FAILED");
    // Code review U8 #4: the last POST (500) may have reached the provider, so the round after it is
    // one delayed reconcile (a claim, so attempts counts it) before FAILED; still only 3 POSTs.
    assertThat(r.get("attempts")).isEqualTo(4);
    ModelStubs.SERVER.verify(3, posts("ORD-1026"));
    assertThat(openHandover("bytekart", "+8801730246633")).isEqualTo("PAYMENT_FAILED");
    assertThat(outbound("bytekart", id)).singleElement()
        .satisfies(m -> assertThat(m.get("cause")).isEqualTo("REFUND_DELAYED"));
  }

  @Test
  void onlyApprovedDueRefundsAreSent() {
    insertRefund("bytekart", "ORD-1012", 4800, "PENDING_APPROVAL", "NONE", "OVER_LIMIT");
    UUID later = insertApprovedRefund("bytekart", "ORD-1017", 1600);
    jdbc.sql("update refund set next_attempt_at = ? where id = ?")
        .params(ts(clockNow().plusSeconds(600)), later).update();
    ModelStubs.SERVER.stubFor(StubbedPaymentsTest.providerRefund().willReturn(aResponse().withStatus(500)));

    worker.runOnce();

    ModelStubs.SERVER.verify(0, posts("ORD-1012"));
    ModelStubs.SERVER.verify(0, posts("ORD-1017"));
    assertThat(refund("bytekart", "ORD-1012").get("state")).isEqualTo("PENDING_APPROVAL");
    assertThat(state(later)).isEqualTo("APPROVED");
  }

  @Test
  void anOpenCircuitSendsNothingAndKeepsTheRefundForLater() {
    UUID id = insertApprovedRefund("greenleaf", "ORD-1051", 820);
    ModelStubs.SERVER.stubFor(refundCall("ORD-1051").willReturn(okJson(paid("greenleaf", "ORD-1051", 820, "prov-1051"))));
    breakers.circuitBreaker("payments").transitionToOpenState();

    worker.runOnce();

    ModelStubs.SERVER.verify(0, posts("ORD-1051"));
    assertThat(state(id)).isEqualTo("APPROVED");
    assertThat(nextAttempt(id)).isAfter(clockNow());
  }

  // --- helpers -------------------------------------------------------------------------------

  private Instant nextAttempt(UUID id) {
    return jdbc.sql("select next_attempt_at from refund where id = ?").param(id)
        .query(java.time.OffsetDateTime.class).single().toInstant();
  }

  private String openHandover(String tenant, String phone) {
    return jdbc.sql("select reason from handover where tenant = ? and from_e164 = ? and status = 'OPEN'")
        .params(tenant, phone).query(String.class).single();
  }

  static MappingBuilder refundCall(String orderId) {
    return StubbedPaymentsTest.providerRefund().withRequestBody(matchingJsonPath("$.order_id", equalTo(orderId)));
  }

  static MappingBuilder list(String tenant, String orderId) {
    return StubbedPaymentsTest.providerList(tenant, orderId);
  }

  static RequestPatternBuilder posts(String orderId) {
    return postRequestedFor(urlPathEqualTo("/pay/refund")).withRequestBody(matchingJsonPath("$.order_id", equalTo(orderId)));
  }

  static RequestPatternBuilder gets(String orderId) {
    return getRequestedFor(urlPathEqualTo("/pay/refunds")).withQueryParam("order_id", equalTo(orderId));
  }

  static String paid(String tenant, String orderId, long amount, String refundId) {
    return "{\"tenant\":\"" + tenant + "\",\"order_id\":\"" + orderId + "\",\"amount_bdt\":" + amount
        + ",\"refund_id\":\"" + refundId + "\"}";
  }
}
