package com.orderdesk.payments;

import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.handover.HandoverReason;
import com.orderdesk.handover.HandoverService;
import com.orderdesk.inbox.ConversationRepository;
import com.orderdesk.refunds.Refund;
import com.orderdesk.refunds.RefundNotifications;
import com.orderdesk.refunds.RefundRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Records what a provider call or a reconcile found, each in its own transaction, fenced by the
 * lease token (a write by a worker that lost its lease changes nothing). Every change is audited
 * with actor SYSTEM (U6-I6); the customer is told once (outbound message).
 */
@Component
public class RefundSettlement {

  private final RefundRepository refunds;
  private final RefundNotifications notifications;
  private final HandoverService handovers;
  private final ConversationRepository conversations;
  private final AuditService audit;
  private final TransactionTemplate tx;
  private final Clock clock;

  public RefundSettlement(RefundRepository refunds, RefundNotifications notifications, HandoverService handovers,
      ConversationRepository conversations, AuditService audit, TransactionTemplate tx, Clock clock) {
    this.refunds = refunds;
    this.notifications = notifications;
    this.handovers = handovers;
    this.conversations = conversations;
    this.audit = audit;
    this.tx = tx;
    this.clock = clock;
  }

  /** The provider has the refund: SUCCEEDED, and the customer is told it was paid. */
  public boolean succeeded(Refund r, String providerRefundId, String action, String actorId) {
    return Boolean.TRUE.equals(tx.execute(s -> {
      Instant now = clock.instant();
      if (!refunds.markSucceeded(r, providerRefundId, now)) {
        return false;
      }
      record(r, action, actorId, Map.of("state", "SUCCEEDED", "providerRefundId", providerRefundId));
      notifications.send(r, RefundNotifications.PAID, now);
      return true;
    }));
  }

  /** Back to APPROVED, due at {@code next}; the next attempt reconciles first (U6-I3). */
  public boolean retry(Refund r, Instant next, String error, String action, String actorId) {
    return Boolean.TRUE.equals(tx.execute(s -> {
      if (!refunds.markRetry(r, next, error, clock.instant())) {
        return false;
      }
      if (action != null) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("state", "APPROVED");
        out.put("nextAttemptAt", next.toString());
        out.put("error", error);
        record(r, action, actorId, out);
      }
      return true;
    }));
  }

  /** FAILED for good: never sent again; a person takes over and the customer is told it is delayed. */
  public boolean failed(Refund r, String error, String actorId) {
    return Boolean.TRUE.equals(tx.execute(s -> {
      Instant now = clock.instant();
      if (!refunds.markFailed(r, error, now)) {
        return false;
      }
      boolean mayHavePaid = refunds.mayHaveReachedProvider(r);
      record(r, "refund.failed", actorId, Map.of("state", "FAILED", "error", error == null ? "" : error,
          "mayHavePaid", mayHavePaid));
      RefundRepository.Customer c = refunds.customer(r);
      conversations.ensure(r.tenant(), c.phoneE164(), now);
      handovers.openOrNote(r.tenant(), c.phoneE164(), HandoverReason.PAYMENT_FAILED, "refund:" + r.id(),
          failedNote(r.orderId(), r.idempotencyKey(), error, mayHavePaid), now, r.policyVersion());
      notifications.send(r, RefundNotifications.DELAYED, now);
      return true;
    }));
  }

  /**
   * The handover note of a FAILED refund. Code review U8 #7: when a request may have reached the
   * provider, the provider may still pay it late, so the person is told to check before paying by
   * hand; a manual payment then would pay the customer twice (invariant 4).
   */
  static String failedNote(String orderId, String idempotencyKey, String error, boolean mayHavePaid) {
    String note = "Refund for " + orderId + " could not be paid: " + error;
    if (!mayHavePaid) {
      return note;
    }
    // The warning goes first: notes are cut at 500 characters and the error can be long.
    return "WARNING: a payment request may have reached the provider and could still be paid. Check"
        + " GET /refunds for " + orderId + " (idempotency key " + idempotencyKey + ") before paying by hand. "
        + note;
  }

  void record(Refund r, String action, String actorId, Map<String, ?> output) {
    Map<String, Object> inputs = new LinkedHashMap<>();
    inputs.put("orderIds", List.of(r.orderId()));
    inputs.put("refundIds", List.of(r.id().toString()));
    inputs.put("attempt", r.attempts());
    inputs.put("idempotencyKey", r.idempotencyKey());
    audit.record(new AuditDraft(r.tenant(), ActorType.SYSTEM, actorId, action, SubjectType.REFUND,
        r.id().toString(), inputs, new LinkedHashMap<>(output), r.policyVersion(), null, null, null));
  }
}
