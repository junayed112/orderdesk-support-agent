package com.orderdesk.actions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.orders.OrderActionRepository;
import com.orderdesk.orders.OrderStatus;
import com.orderdesk.support.ActionsIntegrationTest;
import com.orderdesk.support.FixedClockConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * U5-I1: a status change happens once, however many writers try at the same moment. Customers:
 * bytekart ORD-1007 (repository level), bytekart ORD-1057 (+8801738816302, webhook level).
 */
class F12ConcurrentCancelIT extends ActionsIntegrationTest {

  @Autowired private OrderActionRepository orderActions;
  @Autowired private TransactionTemplate tx;

  @Test
  void eightWritersCancelOneOrderAndExactlyOneSucceeds() throws Exception {
    assumeStatus("bytekart", "ORD-1007", "PACKED", null);
    int writers = 8;
    CountDownLatch ready = new CountDownLatch(writers);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(writers);
    List<Future<Integer>> results = new ArrayList<>();
    try {
      for (int i = 0; i < writers; i++) {
        results.add(pool.submit((Callable<Integer>) () -> {
          ready.countDown();
          go.await();
          return tx.execute(s -> orderActions.cancelIfStatus("bytekart", "ORD-1007", OrderStatus.PACKED,
              FixedClockConfig.NOW));
        }));
      }
      ready.await();
      go.countDown();
      int total = 0;
      for (Future<Integer> f : results) {
        total += f.get();
      }
      assertThat(total).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
    assertThat(status("bytekart", "ORD-1007")).isEqualTo("CANCELLED");
  }

  @Test
  void twoCancelMessagesAtOnceChangeTheOrderOnce() throws Exception {
    assumeStatus("bytekart", "ORD-1057", "PLACED", null);
    understands("ORD-1057", "EN", "CANCEL", "ORD-1057");
    String a = event("u5-cc-a", "bytekart", "+8801738816302", 1, "cancel ORD-1057 now");
    String b = event("u5-cc-b", "bytekart", "+8801738816302", 2, "I said cancel ORD-1057");
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<JsonNode> fa = pool.submit(() -> {
        go.await();
        return post(a);
      });
      Future<JsonNode> fb = pool.submit(() -> {
        go.await();
        return post(b);
      });
      go.countDown();
      fa.get();
      fb.get();
    } finally {
      pool.shutdownNow();
    }
    assertThat(status("bytekart", "ORD-1057")).isEqualTo("CANCELLED");
    assertThat(count("select count(*) from audit_entry where tenant = 'bytekart' and action = 'order.status_changed'"
        + " and subject_id = 'ORD-1057'")).isEqualTo(1);
  }
}
