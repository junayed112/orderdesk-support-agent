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
      AuditService audit, TransactionTemplate tx, OutboxProperties properties, Clock clock,
      PaymentsProperties paymentsProperties) {
    requireLeaseCoversCalls(properties.lease(),
        paymentsProperties.connectTimeout().plus(paymentsProperties.readTimeout()));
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

  /**
   * One refund may make three provider calls in a round (reconcile, send, the last reconcile), and
   * the lease must outlast them, or recovery takes over a live send (code review U7 #3).
   */
  static void requireLeaseCoversCalls(Duration lease, Duration oneCall) {
    Duration needed = oneCall.multipliedBy(3);
    if (lease.compareTo(needed) <= 0) {
      throw new IllegalStateException("orderdesk.outbox.lease (" + lease + ") must be longer than three"
          + " provider calls (3 x (connect-timeout + read-timeout) = " + needed + ")");
    }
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
    // Code review U7 #3: claim only what runs at once, so every claimed refund starts at once and
    // its lease is not spent waiting for a permit.
    int claim = Math.max(1, Math.min(properties.batchSize(), properties.concurrency()));
    List<Refund> claimed = tx.execute(s -> {
      List<Refund> rows = refunds.claimDue(now, now.plus(properties.lease()), claim);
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
          retryOrFail(r, "reconcile failed: " + e.getMessage(), true, false);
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
        case SendResult.Paid p -> retryOrFail(r, "200 without a refund id", false, true); // the reconcile will find it
        case SendResult.Retry retry -> retryOrFail(r, retry.detail(), false, mayHaveReached(retry));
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

  /**
   * The same rule as {@link RefundRepository#mayHaveReachedProvider}, for the POST of this round: only
   * an open circuit or a refused connection proves that nothing reached the provider.
   */
  static boolean mayHaveReached(SendResult.Retry retry) {
    String detail = retry.detail() == null ? "" : retry.detail();
    return !detail.equals("CIRCUIT_OPEN") && !detail.startsWith("connection error: ConnectException");
  }

  private void retryOrFail(Refund r, String error, boolean reconcileJustFailed, boolean sentMayHaveReached) {
    if (r.attempts() < properties.maxAttempts()) {
      Instant next = clock.instant().plus(Duration.ofMillis(backoff.apply(r.attempts())));
      settlement.retry(r, next, error, null, ACTOR);
      return;
    }
    giveUp(r, error, reconcileJustFailed, sentMayHaveReached);
  }

  /**
   * Code review U7 #1: the last attempt did not settle the refund. Never FAILED while the provider
   * may have paid: reconcile first. Found: SUCCEEDED. Not there: FAILED (a person takes over), except
   * that right after a POST that may have reached the provider (a timeout, or a 200 without an id)
   * "not listed yet" is no proof (code review U8 #4): the refund waits backoff-max for one delayed
   * reconcile, which settles it (found: SUCCEEDED, still nothing: FAILED). The provider cannot say:
   * FAILED only if no request can have reached it; otherwise the refund stays for the next reconcile
   * (no further POST: the attempts are used up) and an alert is logged.
   */
  private void giveUp(Refund r, String error, boolean reconcileJustFailed, boolean sentMayHaveReached) {
    String unknown = error;
    if (!reconcileJustFailed) {
      try {
        Optional<ProviderRefund> found = payments.find(r.tenant(), r.orderId());
        if (found.isPresent()) {
          settlement.succeeded(r, found.get().refundId(), "refund.reconciled", ACTOR);
        } else if (sentMayHaveReached) {
          log.warn("refund {} ({}/{}): the last POST may have reached the provider ({}) and the refund is not"
              + " listed yet; one more reconcile after {}, never sent again", r.id(), r.tenant(), r.orderId(),
              error, properties.backoffMax());
          settlement.retry(r, clock.instant().plus(properties.backoffMax()),
              error + "; not listed yet, reconciling again", "refund.outcome_unknown", ACTOR);
        } else {
          settlement.failed(r, error, ACTOR);
        }
        return;
      } catch (ReconcileException e) {
        unknown = error + "; reconcile failed: " + e.getMessage();
      }
    }
    if (!refunds.mayHaveReachedProvider(r)) {
      settlement.failed(r, unknown + " (no request reached the provider)", ACTOR);
      return;
    }
    log.error("ALERT refund {} ({}/{}): attempts used up and the provider cannot say whether it paid;"
        + " left for the next reconcile, never sent again: {}", r.id(), r.tenant(), r.orderId(), unknown);
    settlement.retry(r, clock.instant().plus(properties.backoffMax()), unknown + "; outcome unknown",
        "refund.outcome_unknown", ACTOR);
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
