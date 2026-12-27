package com.orderdesk.payments;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.StubbedPaymentsTest;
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
 * U6-I1 / U6-I5: workers running at once never send the same refund twice ({@code FOR UPDATE SKIP
 * LOCKED} + lease), and a live lease held by another worker is respected. Orders: greenleaf
 * ORD-1054, ORD-1055, ORD-1056, ORD-1058, ORD-1059, ORD-1004.
 */
class F17ConcurrentWorkersIT extends StubbedPaymentsTest {

  private static final String[] ORDERS = {"ORD-1054", "ORD-1055", "ORD-1056", "ORD-1058", "ORD-1059"};
  private static final long[] AMOUNTS = {1300, 1020, 340, 680, 1300};

  @Autowired RefundOutboxWorker worker;

  @Test
  void fourWorkersAtOnceSendEachRefundExactlyOnce() throws Exception {
    List<UUID> ids = new ArrayList<>();
    for (int i = 0; i < ORDERS.length; i++) {
      ids.add(insertApprovedRefund("greenleaf", ORDERS[i], AMOUNTS[i]));
      ModelStubs.SERVER.stubFor(F17RefundOutboxWorkerIT.refundCall(ORDERS[i])
          .willReturn(okJson(F17RefundOutboxWorkerIT.paid("greenleaf", ORDERS[i], AMOUNTS[i], "prov-" + i))
              .withFixedDelay(300)));
    }

    int workers = 4;
    CountDownLatch ready = new CountDownLatch(workers);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    try {
      List<Future<Integer>> runs = new ArrayList<>();
      for (int w = 0; w < workers; w++) {
        runs.add(pool.submit(() -> {
          ready.countDown();
          go.await();
          return worker.runOnce();
        }));
      }
      ready.await();
      go.countDown();
      for (Future<Integer> f : runs) {
        f.get();
      }
    } finally {
      pool.shutdownNow();
    }

    for (int i = 0; i < ORDERS.length; i++) {
      ModelStubs.SERVER.verify(1, F17RefundOutboxWorkerIT.posts(ORDERS[i]));
      assertThat(state(ids.get(i))).isEqualTo("SUCCEEDED");
      assertThat(audits("greenleaf", "refund.sending", ids.get(i).toString())).hasSize(1);
      assertThat(outbound("greenleaf", ids.get(i))).hasSize(1);
    }
  }

  @Test
  void aLiveLeaseIsLeftAloneAndAnExpiredOneIsReconciledFirst() {
    UUID id = insertApprovedRefund("greenleaf", "ORD-1004", 2460);
    jdbc.sql("update refund set state = 'SENDING', attempts = 1, lease_token = ?, lease_until = ? where id = ?")
        .params(UUID.randomUUID(), ts(clockNow().plusSeconds(30)), id).update();
    ModelStubs.SERVER.stubFor(F17RefundOutboxWorkerIT.refundCall("ORD-1004")
        .willReturn(okJson(F17RefundOutboxWorkerIT.paid("greenleaf", "ORD-1004", 2460, "prov-1004"))));
    ModelStubs.SERVER.stubFor(F17RefundOutboxWorkerIT.list("greenleaf", "ORD-1004")
        .willReturn(okJson("{\"refunds\":[" + F17RefundOutboxWorkerIT.paid("greenleaf", "ORD-1004", 2460, "prov-1004")
            + "]}")));

    worker.runOnce();
    ModelStubs.SERVER.verify(0, F17RefundOutboxWorkerIT.posts("ORD-1004"));
    ModelStubs.SERVER.verify(0, F17RefundOutboxWorkerIT.gets("ORD-1004"));
    assertThat(state(id)).isEqualTo("SENDING");

    expireLease(id);
    worker.runOnce();

    assertThat(state(id)).isEqualTo("SUCCEEDED");
    ModelStubs.SERVER.verify(1, F17RefundOutboxWorkerIT.gets("ORD-1004"));
    ModelStubs.SERVER.verify(0, F17RefundOutboxWorkerIT.posts("ORD-1004"));
  }
}
