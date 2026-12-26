package com.orderdesk.refunds;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.payments.RefundOutboxWorker;
import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.StubbedPaymentsTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * F18: a refund left SENDING by a crash (lease expired) is reconciled with the provider: found →
 * SUCCEEDED without a new call; not found → APPROVED and due now, then paid once. Orders: greenleaf
 * ORD-1011, ORD-1018, ORD-1019, ORD-1021. Payment stubs as in F17 (WireMock under /pay).
 */
class F18RecoveryRunnerIT extends StubbedPaymentsTest {

  @Autowired RecoveryRunner recovery;
  @Autowired RefundOutboxWorker worker;

  @Test
  void aRefundTheProviderAlreadyPaidIsMarkedPaidWithoutCallingAgain() {
    UUID id = crashedWhileSending("ORD-1011", 340);
    ModelStubs.SERVER.stubFor(StubbedPaymentsTest.providerList("greenleaf", "ORD-1011")
        .willReturn(okJson("{\"refunds\":[" + paid("ORD-1011", 340, "prov-1011") + "]}")));

    recovery.sweep();

    assertThat(state(id)).isEqualTo("SUCCEEDED");
    assertThat(refund("greenleaf", "ORD-1011").get("provider_refund_id")).isEqualTo("prov-1011");
    ModelStubs.SERVER.verify(0, posts("ORD-1011"));
    assertThat(audits("greenleaf", "refund.recovered", id.toString())).singleElement().satisfies(a -> {
      assertThat(a.get("actor_type")).isEqualTo("SYSTEM");
      assertThat((String) a.get("output")).contains("SUCCEEDED");
    });
    assertThat(outbound("greenleaf", id)).singleElement()
        .satisfies(m -> assertThat(m.get("cause")).isEqualTo("REFUND_PAID"));
  }

  @Test
  void aRefundTheProviderNeverSawIsQueuedAgainAndPaidOnce() {
    UUID id = crashedWhileSending("ORD-1018", 1640);
    ModelStubs.SERVER.stubFor(StubbedPaymentsTest.providerList("greenleaf", "ORD-1018")
        .willReturn(okJson("{\"refunds\":[]}")));

    recovery.sweep();

    assertThat(state(id)).isEqualTo("APPROVED");
    assertThat(jdbc.sql("select next_attempt_at <= ? from refund where id = ?").params(ts(clockNow()), id)
        .query(Boolean.class).single()).as("due now").isTrue();
    assertThat(audits("greenleaf", "refund.recovered", id.toString())).singleElement()
        .satisfies(a -> assertThat((String) a.get("output")).contains("APPROVED"));

    ModelStubs.SERVER.stubFor(F18RecoveryRunnerIT.refundCall("ORD-1018").willReturn(okJson(paid("ORD-1018", 1640, "prov-1018"))));
    worker.runOnce();

    assertThat(state(id)).isEqualTo("SUCCEEDED");
    ModelStubs.SERVER.verify(1, posts("ORD-1018"));
  }

  @Test
  void aRefundStillLeasedByALiveWorkerIsLeftAlone() {
    UUID id = crashedWhileSending("ORD-1019", 1950);
    jdbc.sql("update refund set lease_until = ? where id = ?").params(ts(clockNow().plus(Duration.ofSeconds(40))), id)
        .update();

    recovery.sweep();

    assertThat(state(id)).isEqualTo("SENDING");
    ModelStubs.SERVER.verify(0, com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(
        com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo("/pay/refunds"))
        .withQueryParam("order_id", com.github.tomakehurst.wiremock.client.WireMock.equalTo("ORD-1019")));
    assertThat(audits("greenleaf", "refund.recovered", id.toString())).isEmpty();
  }

  @Test
  void twoSweepsAtOnceRecoverTheRefundOnce() throws Exception {
    UUID id = crashedWhileSending("ORD-1021", 820);
    ModelStubs.SERVER.stubFor(StubbedPaymentsTest.providerList("greenleaf", "ORD-1021")
        .willReturn(okJson("{\"refunds\":[" + paid("ORD-1021", 820, "prov-1021") + "]}").withFixedDelay(300)));

    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<?>> runs = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        runs.add(pool.submit(() -> {
          ready.countDown();
          go.await();
          recovery.sweep();
          return null;
        }));
      }
      ready.await();
      go.countDown();
      for (Future<?> f : runs) {
        f.get();
      }
    } finally {
      pool.shutdownNow();
    }

    assertThat(state(id)).isEqualTo("SUCCEEDED");
    assertThat(audits("greenleaf", "refund.recovered", id.toString())).hasSize(1);
    assertThat(outbound("greenleaf", id)).hasSize(1);
  }

  /** An approved refund that a worker claimed, committed as SENDING, and then died with. */
  private UUID crashedWhileSending(String orderId, long amount) {
    UUID id = insertApprovedRefund("greenleaf", orderId, amount);
    jdbc.sql("update refund set state = 'SENDING', attempts = 1, lease_token = ?, lease_until = ? where id = ?")
        .params(UUID.randomUUID(), ts(clockNow().minus(Duration.ofSeconds(1))), id).update();
    return id;
  }

  private static com.github.tomakehurst.wiremock.client.MappingBuilder refundCall(String orderId) {
    return StubbedPaymentsTest.providerRefund().withRequestBody(
        com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath("$.order_id",
            com.github.tomakehurst.wiremock.client.WireMock.equalTo(orderId)));
  }

  private static com.github.tomakehurst.wiremock.matching.RequestPatternBuilder posts(String orderId) {
    return com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(
            com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo("/pay/refund"))
        .withRequestBody(com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath("$.order_id",
            com.github.tomakehurst.wiremock.client.WireMock.equalTo(orderId)));
  }

  private static String paid(String orderId, long amount, String refundId) {
    return "{\"tenant\":\"greenleaf\",\"order_id\":\"" + orderId + "\",\"amount_bdt\":" + amount
        + ",\"refund_id\":\"" + refundId + "\"}";
  }
}
