package com.orderdesk.refunds;

import com.orderdesk.inbox.EventRecoverySweeper;
import com.orderdesk.payments.OutboxProperties;
import com.orderdesk.payments.PaymentsClient;
import com.orderdesk.payments.ProviderRefund;
import com.orderdesk.payments.ReconcileException;
import com.orderdesk.payments.RefundSettlement;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F18: on start-up and every {@code sweep-interval}, finishes what a crash left behind. A refund
 * left SENDING (lease expired) is reconciled: the provider has it → SUCCEEDED, no new call; it does
 * not → APPROVED and due now, so the worker sends it again with the same key. Only expired leases
 * are taken, so a live worker is never displaced (U6 Q8). Events left PROCESSING are finished by
 * {@link EventRecoverySweeper}.
 */
@Component
public class RecoveryRunner {

  static final String ACTOR = "system:recovery";
  private static final Logger log = LoggerFactory.getLogger(RecoveryRunner.class);

  private final RefundRepository refunds;
  private final PaymentsClient payments;
  private final RefundSettlement settlement;
  private final EventRecoverySweeper events;
  private final TransactionTemplate tx;
  private final RecoveryProperties properties;
  private final OutboxProperties outbox;
  private final Clock clock;

  public RecoveryRunner(RefundRepository refunds, PaymentsClient payments, RefundSettlement settlement,
      EventRecoverySweeper events, TransactionTemplate tx, RecoveryProperties properties,
      OutboxProperties outbox, Clock clock) {
    this.refunds = refunds;
    this.payments = payments;
    this.settlement = settlement;
    this.events = events;
    this.tx = tx;
    this.properties = properties;
    this.outbox = outbox;
    this.clock = clock;
  }

  @EventListener(ApplicationReadyEvent.class)
  void onStart() {
    run();
  }

  @Scheduled(fixedDelayString = "${orderdesk.recovery.sweep-interval:30s}",
      initialDelayString = "${orderdesk.recovery.sweep-interval:30s}")
  void periodic() {
    run();
  }

  private void run() {
    if (!properties.enabled()) {
      return;
    }
    try {
      int r = sweep();
      int e = events.sweep();
      if (r + e > 0) {
        log.warn("recovery: {} refund(s) and {} event(s) left behind by a crash were taken over", r, e);
      }
    } catch (RuntimeException ex) {
      log.warn("recovery sweep failed; the next sweep tries again: {}", ex.toString());
    }
  }

  /** Reconciles every refund left SENDING with an expired lease; returns how many were taken. */
  public int sweep() {
    Instant now = clock.instant();
    List<Refund> stuck = tx.execute(s -> refunds.claimAbandoned(now, now.plus(outbox.lease()), properties.batchSize()));
    if (stuck == null) {
      return 0;
    }
    for (Refund r : stuck) {
      recover(r);
    }
    return stuck.size();
  }

  private void recover(Refund r) {
    Optional<ProviderRefund> found;
    try {
      found = payments.find(r.tenant(), r.orderId());
    } catch (ReconcileException e) {
      // Unknown whether the money moved: leave it SENDING; the lease expires and the next sweep retries.
      log.warn("recovery: refund {} could not be reconciled ({}); trying again later", r.id(), e.getMessage());
      return;
    }
    if (found.isPresent()) {
      if (settlement.succeeded(r, found.get().refundId(), "refund.recovered", ACTOR)) {
        return;
      }
    } else {
      Instant now = clock.instant();
      if (settlement.retry(r, now, "recovered after a crash: not at the provider", "refund.recovered", ACTOR)) {
        return;
      }
    }
    log.info("recovery: refund {} was settled by another owner meanwhile", r.id());
  }
}
