package com.orderdesk.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.support.StubbedPaymentsTest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * F18 / plan Q9: an event left PROCESSING by a crash (30 s lease expired) is finished by the sweeper
 * without waiting for a redelivery, exactly once. Customers with no orders: aurora +8801799180001,
 * +8801799180002, +8801799180003.
 */
class F18EventRecoveryIT extends StubbedPaymentsTest {

  @Autowired EventRecoverySweeper sweeper;

  @Test
  void anAbandonedEventIsFinishedAndAudited() {
    leaveProcessingRow(event("u6-ev-1", "aurora", "+8801799180001", 1, "hello, where is my order?"),
        ts(clockNow().minusSeconds(1)));

    sweeper.sweep();

    Map<String, Object> row = row("u6-ev-1");
    assertThat(row.get("state")).isEqualTo("DONE");
    assertThat(row.get("response")).isNotNull();
    assertThat(audits("aurora", "event.recovered", "u6-ev-1")).singleElement()
        .satisfies(a -> assertThat(a.get("actor_type")).isEqualTo("SYSTEM"));
    assertThat(post(event("u6-ev-1", "aurora", "+8801799180001", 1, "hello, where is my order?"))
        .path("status").asText()).as("a redelivery gets the stored answer").isEqualTo("DUPLICATE");
  }

  @Test
  void anEventStillLeasedIsLeftAlone() {
    leaveProcessingRow(event("u6-ev-2", "aurora", "+8801799180002", 1, "hello"),
        ts(clockNow().plus(Duration.ofSeconds(20))));

    sweeper.sweep();

    assertThat(row("u6-ev-2").get("state")).isEqualTo("PROCESSING");
    assertThat(audits("aurora", "event.recovered", "u6-ev-2")).isEmpty();
  }

  @Test
  void twoSweepersAtOnceFinishTheEventOnce() throws Exception {
    leaveProcessingRow(event("u6-ev-3", "aurora", "+8801799180003", 1, "hello there"),
        ts(clockNow().minusSeconds(5)));

    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<?>> runs = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        runs.add(pool.submit(() -> {
          ready.countDown();
          go.await();
          sweeper.sweep();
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

    assertThat(row("u6-ev-3").get("state")).isEqualTo("DONE");
    assertThat(audits("aurora", "event.recovered", "u6-ev-3")).hasSize(1);
    assertThat(count("select count(*) from audit_entry where tenant = 'aurora' and subject_id = 'u6-ev-3'"
        + " and action = 'reply.composed'")).isEqualTo(1);
  }

  private Map<String, Object> row(String eventId) {
    return jdbc.sql("select state, response::text as response from inbound_event where tenant = 'aurora'"
        + " and event_id = ?").param(eventId).query().singleRow();
  }

  private void leaveProcessingRow(String body, OffsetDateTime leaseUntil) {
    InboundEvent e = new InboundEventParser(Set.of("aurora", "bytekart", "greenleaf"), 4000).parse(body);
    OffsetDateTime now = ts(clockNow());
    jdbc.sql("insert into conversation (tenant, from_e164, last_seq, created_at, updated_at)"
            + " values (?, ?, 0, ?, ?) on conflict do nothing")
        .params(e.tenant(), e.fromE164(), now, now).update();
    jdbc.sql("insert into inbound_event (tenant, event_id, from_e164, seq, sent_at, text, body_hash, received_at,"
            + " state, lease_until, lease_token) values (?, ?, ?, ?, ?, ?, ?, ?, 'PROCESSING', ?, gen_random_uuid())")
        .params(e.tenant(), e.eventId(), e.fromE164(), e.seq(), ts(e.sentAt()), e.text(), e.bodyHash(),
            now.minusMinutes(1), leaseUntil)
        .update();
  }
}
