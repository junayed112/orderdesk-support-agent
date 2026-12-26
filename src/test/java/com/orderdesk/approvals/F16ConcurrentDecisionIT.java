package com.orderdesk.approvals;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.StubbedPaymentsTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * U6-I3: two approvers deciding the same refund at once → exactly one decision wins, the other
 * gets 409. Orders: aurora ORD-1044, ORD-1055.
 */
class F16ConcurrentDecisionIT extends StubbedPaymentsTest {

  @Test
  void approveAndRejectAtTheSameTimeGiveOneDecision() throws Exception {
    UUID id = insertRefund("aurora", "ORD-1044", 13600, "PENDING_APPROVAL", "NONE", "OVER_LIMIT");

    List<HttpStatus> statuses = race(
        () -> (HttpStatus) decide("alice", id, "APPROVE", "fine").getStatusCode(),
        () -> (HttpStatus) decide("carol", id, "REJECT", "not fine").getStatusCode());

    assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
    long approved = audits("aurora", "refund.approved", id.toString()).size();
    long rejected = audits("aurora", "refund.rejected", id.toString()).size();
    assertThat(approved + rejected).isEqualTo(1);
    assertThat(state(id)).isEqualTo(approved == 1 ? "APPROVED" : "REJECTED");
    assertThat(outbound("aurora", id)).hasSize(rejected == 1 ? 1 : 0);
  }

  @Test
  void manyApprovesAtOnceAuditOneDecision() throws Exception {
    UUID id = insertRefund("aurora", "ORD-1055", 13600, "PENDING_APPROVAL", "NONE", "OVER_LIMIT");
    List<Callable<HttpStatus>> calls = new ArrayList<>();
    for (int i = 0; i < 8; i++) {
      String who = i % 2 == 0 ? "alice" : "carol";
      calls.add(() -> (HttpStatus) decide(who, id, "APPROVE", "ok").getStatusCode());
    }

    List<HttpStatus> statuses = race(calls.toArray(Callable[]::new));

    assertThat(statuses).filteredOn(s -> s == HttpStatus.OK).hasSize(1);
    assertThat(statuses).filteredOn(s -> s == HttpStatus.CONFLICT).hasSize(7);
    assertThat(audits("aurora", "refund.approved", id.toString())).hasSize(1);
  }

  @SafeVarargs
  private static List<HttpStatus> race(Callable<HttpStatus>... calls) throws Exception {
    CountDownLatch ready = new CountDownLatch(calls.length);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(calls.length);
    try {
      List<Future<HttpStatus>> futures = new ArrayList<>();
      for (Callable<HttpStatus> c : calls) {
        futures.add(pool.submit(() -> {
          ready.countDown();
          go.await();
          return c.call();
        }));
      }
      ready.await();
      go.countDown();
      List<HttpStatus> out = new ArrayList<>();
      for (Future<HttpStatus> f : futures) {
        out.add(f.get());
      }
      return out;
    } finally {
      pool.shutdownNow();
    }
  }
}
