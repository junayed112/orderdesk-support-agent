package com.orderdesk.handover;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.inbox.ConversationRepository;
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
 * U5-I4: at most one open handover per conversation, even when several requests race in separate
 * transactions (the partial unique index decides). Customer: aurora +8801717784483.
 */
class F14ConcurrentHandoverIT extends ActionsIntegrationTest {

  private static final String PHONE = "+8801717784483";

  @Autowired private HandoverService handovers;
  @Autowired private ConversationRepository conversations;
  @Autowired private TransactionTemplate tx;

  @Test
  void sixRacingRequestsOpenOneHandoverAndTheRestBecomeNotes() throws Exception {
    tx.executeWithoutResult(s -> conversations.ensure("aurora", PHONE, FixedClockConfig.NOW));
    int racers = 6;
    CountDownLatch ready = new CountDownLatch(racers);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(racers);
    List<Future<HandoverOutcome>> results = new ArrayList<>();
    try {
      for (int i = 0; i < racers; i++) {
        String eventId = "u5-hc-" + i;
        results.add(pool.submit((Callable<HandoverOutcome>) () -> {
          ready.countDown();
          go.await();
          return tx.execute(s -> handovers.openOrNote("aurora", PHONE, HandoverReason.CUSTOMER_ASKED, eventId,
              "human please", FixedClockConfig.NOW, "aurora@v2"));
        }));
      }
      ready.await();
      go.countDown();
      int opened = 0;
      for (Future<HandoverOutcome> f : results) {
        if (f.get().opened()) {
          opened++;
        }
      }
      assertThat(opened).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
    assertThat(handovers("aurora", PHONE)).singleElement().satisfies(h -> {
      assertThat(h.get("status")).isEqualTo("OPEN");
      assertThat(((Number) h.get("notes")).intValue()).isEqualTo(racers);
    });
  }
}
