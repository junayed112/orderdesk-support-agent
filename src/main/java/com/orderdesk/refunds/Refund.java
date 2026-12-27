package com.orderdesk.refunds;

import com.orderdesk.agent.Reason;
import java.time.Instant;
import java.util.UUID;

/** One row of {@code refund}: at most one per {@code (tenant, order_id)} (invariant 4). */
public record Refund(
    UUID id,
    String tenant,
    String orderId,
    long amountBdt,
    Reason reason,
    Evidence evidence,
    ForcedReason forcedReason,
    RefundState state,
    String idempotencyKey,
    String requestedEventId,
    String policyVersion,
    String decidedBy,
    Instant decidedAt,
    String decisionReason,
    String providerRefundId,
    int attempts,
    Instant nextAttemptAt,
    UUID leaseToken,
    Instant leaseUntil,
    String lastError,
    Instant createdAt,
    Instant updatedAt,
    int version) {

  /** The provider key: the same for every attempt of this order's refund. */
  public static String keyFor(String tenant, String orderId) {
    return "refund:" + tenant + ":" + orderId;
  }
}
