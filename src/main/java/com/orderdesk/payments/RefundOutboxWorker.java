package com.orderdesk.payments;

import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.refunds.Refund;
import com.orderdesk.refunds.RefundRepository;
import io.github.resilience4j.core.IntervalFunction;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F17: sends approved refunds to the provider exactly once. Claim (SENDING, lease, attempt counted)
 * and commit; then, from the second attempt, reconcile with {@code GET /refunds}; only then
 * {@code POST /refund} with the order's key; then record the outcome (U6-I2, U6-I3). Retries are
 * scheduled in the database with exponential backoff and jitter, never in memory.
 */
@Component
public class RefundOutboxWorker {

  static final String ACTOR = "system:payments-outbox";
  private static final Logger log = LoggerFactory.getLogger(RefundOutboxWorker.class);

  private final RefundRepository refunds;
  private final PaymentsClient payments;
  private final RefundSettlement settlement;
  private final AuditService audit;
  private final TransactionTemplate tx;
  private final OutboxProperties properties;
  private final Clock clock;
  private final IntervalFunction backoff;

  public RefundOutboxWorker(RefundRepository refunds, PaymentsClient payments, RefundSettlement settlement,
      AuditService audit, TransactionTemplate tx, OutboxProperties properties, Clock clock) {
    this.refunds = refunds;
    this.payments = payments;
    this.settlement = settlement;
    this.audit = audit;
    this.tx = tx;
    this.properties = properties;
    this.clock = clock;
    this.backoff = IntervalFunction.ofExponentialRandomBackoff(properties.backoffInitial(),
        properties.backoffMultiplier(), 0.5, properties.backoffMax());
  }

  @Scheduled(fixedDelayString = "${orderdesk.outbox.poll-interval:1s}",
      initialDelayString = "${orderdesk.outbox.poll-interval:1s}")
  void poll() {
    if (!properties.enabled()) {
      return;
    }
    try {
      runOnce();
    } catch (RuntimeException e) {
      log.warn("payment outbox poll failed; the next poll tries again: {}", e.toString());
    }
  }

  /** One round: claims due refunds and handles each; returns how many were claimed. */
  public int runOnce() {
    Instant now = clock.instant();
    List<Refund> claimed = tx.execute(s -> {
      List<Refund> rows = refunds.claimDue(now, now.plus(properties.lease()), properties.batchSize());
      rows.forEach(r -> record(r, "refund.sending", Map.of("state", "SENDING", "attempt", r.attempts(),
          "leaseUntil", r.leaseUntil().toString())));
      return rows;
    });
    if (claimed == null || claimed.isEmpty()) {
      return 0;
    }
    if (claimed.size() == 1 || properties.concurrency() <= 1) {
      claimed.forEach(this::process);
      return claimed.size();
    }
    Semaphore permits = new Semaphore(properties.concurrency());
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      for (Refund r : claimed) {
        pool.submit(() -> {
          permits.acquireUninterruptibly();
          try {
            process(r);
          } finally {
            permits.release();
          }
        });
      }
    } // close() waits for every refund of the round
    return claimed.size();
  }

  private void process(Refund r) {
    try {
      if (r.attempts() > 1) {
        Optional<ProviderRefund> found;
        try {
          found = payments.find(r.tenant(), r.orderId());
        } catch (ReconcileException e) {
          retryOrFail(r, "reconcile failed: " + e.getMessage());
          return;
        }
        if (found.isPresent()) {
          settlement.succeeded(r, found.get().refundId(), "refund.reconciled", ACTOR);
          return;
        }
      }
      if (r.attempts() > properties.maxAttempts()) {
        settlement.failed(r, "no payment after " + properties.maxAttempts() + " attempts", ACTOR);
        return;
      }
      long start = System.nanoTime();
      SendResult result = payments.send(r.idempotencyKey(), r.tenant(), r.orderId(), r.amountBdt());
      attempt(r, result, (System.nanoTime() - start) / 1_000_000);
      switch (result) {
        case SendResult.Paid p when p.refundId() != null && !p.refundId().isBlank() ->
            settlement.succeeded(r, p.refundId(), "refund.succeeded", ACTOR);
        case SendResult.Paid p -> retryOrFail(r, "200 without a refund id"); // the reconcile will find it
        case SendResult.Retry retry -> retryOrFail(r, retry.detail());
        case SendResult.Fatal fatal -> {
          log.error("ALERT refund {} ({}/{}) refused by the provider: {}; a person takes over",
              r.id(), r.tenant(), r.orderId(), fatal.detail());
          settlement.failed(r, fatal.detail(), ACTOR);
        }
      }
    } catch (RuntimeException e) {
      // The row stays SENDING; its lease expires and the next claim or the recovery reconciles it.
      log.error("refund {} ({}/{}): unexpected error, left for reconcile", r.id(), r.tenant(), r.orderId(), e);
    }
  }

  private void retryOrFail(Refund r, String error) {
    if (r.attempts() >= properties.maxAttempts()) {
      settlement.failed(r, error, ACTOR);
      return;
    }
    Instant next = clock.instant().plus(Duration.ofMillis(backoff.apply(r.attempts())));
    settlement.retry(r, next, error, null, ACTOR);
  }

  private void attempt(Refund r, SendResult result, long latencyMs) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("status", result.status());
    out.put("detail", result.detail());
    out.put("outcome", result.getClass().getSimpleName().toUpperCase());
    tx.executeWithoutResult(s -> audit.record(new AuditDraft(r.tenant(), ActorType.SYSTEM, ACTOR, "payment.attempt",
        SubjectType.REFUND, r.id().toString(), inputs(r), out, r.policyVersion(), null, null,
        (int) Math.min(Integer.MAX_VALUE, latencyMs))));
  }

  private void record(Refund r, String action, Map<String, ?> output) {
    audit.record(new AuditDraft(r.tenant(), ActorType.SYSTEM, ACTOR, action, SubjectType.REFUND, r.id().toString(),
        inputs(r), new LinkedHashMap<>(output), r.policyVersion(), null, null, null));
  }

  private static Map<String, Object> inputs(Refund r) {
    Map<String, Object> in = new LinkedHashMap<>();
    in.put("orderIds", List.of(r.orderId()));
    in.put("refundIds", List.of(r.id().toString()));
    in.put("attempt", r.attempts());
    in.put("idempotencyKey", r.idempotencyKey());
    in.put("amountBdt", r.amountBdt());
    return in;
  }
}
