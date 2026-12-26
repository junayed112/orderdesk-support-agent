package com.orderdesk.refunds;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.agent.Reason;
import com.orderdesk.support.StubbedPaymentsTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * U6-I1: at most one refund per (tenant, order_id), however many requests race. Customers: aurora
 * ORD-1015 (+8801785893910, webhook level; no other aurora order), aurora ORD-1027 (repository level).
 * Not ORD-1027 at webhook level: its customer also owns ORD-1004, whose refund other classes approve
 * and fail, which opens a handover for that customer.
 */
class F15ConcurrentRequestIT extends StubbedPaymentsTest {

  @Autowired RefundRepository refunds;
  @Autowired TransactionTemplate tx;

  @Test
  void twoRequestsForTheSameOrderAtOnceGiveOneRefund() throws Exception {
    refundRequest("ORD-1015", "EN", "ORD-1015", "DAMAGED");
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<JsonNode>> results = new ArrayList<>();
      for (int seq = 1; seq <= 2; seq++) {
        int s = seq;
        results.add(pool.submit((Callable<JsonNode>) () -> {
          go.await();
          return send("u6-cr-" + s, "aurora", "+8801785893910", s, "saree ORD-1015 is torn, refund please #" + s);
        }));
      }
      go.countDown();
      Set<String> ids = new java.util.HashSet<>();
      for (Future<JsonNode> f : results) {
        JsonNode r = f.get();
        ids.add(action(r).path("refundId").asText());
        assertThat(action(r).path("result").asText()).isEqualTo("PENDING_APPROVAL");
      }
      assertThat(ids).as("both report the same refund").hasSize(1);
    } finally {
      pool.shutdownNow();
    }
    assertThat(count("select count(*) from refund where tenant = 'aurora' and order_id = 'ORD-1015'")).isEqualTo(1);
  }

  @Test
  void theRepositoryKeepsTheFirstRowWhenTwoInsertsRace() throws Exception {
    int racers = 6;
    CountDownLatch ready = new CountDownLatch(racers);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(racers);
    try {
      List<Future<Refund>> results = new ArrayList<>();
      for (int i = 0; i < racers; i++) {
        int n = i;
        results.add(pool.submit((Callable<Refund>) () -> {
          ready.countDown();
          go.await();
          return tx.execute(s -> refunds.createIfAbsent(draft("ORD-1027", "u6-race-" + n)));
        }));
      }
      ready.await();
      go.countDown();
      Set<UUID> ids = new java.util.HashSet<>();
      for (Future<Refund> f : results) {
        ids.add(f.get().id());
      }
      assertThat(ids).as("every racer gets the stored row").hasSize(1);
    } finally {
      pool.shutdownNow();
    }
    assertThat(count("select count(*) from refund where tenant = 'aurora' and order_id = 'ORD-1027'")).isEqualTo(1);
    assertThat(jdbc.sql("select requested_event_id from refund where tenant = 'aurora' and order_id = 'ORD-1027'")
        .query(String.class).list().stream().collect(Collectors.toSet())).hasSize(1);
  }

  private static Refund draft(String orderId, String eventId) {
    Instant now = Instant.parse("2026-12-21T04:00:00Z");
    return new Refund(UUID.randomUUID(), "aurora", orderId, 6800, Reason.DAMAGED, Evidence.PHOTO_MISSING,
        ForcedReason.EVIDENCE, RefundState.PENDING_APPROVAL, "refund:aurora:" + orderId, eventId, "aurora@v2",
        null, null, null, null, 0, null, null, null, null, now, now, 0);
  }
}
