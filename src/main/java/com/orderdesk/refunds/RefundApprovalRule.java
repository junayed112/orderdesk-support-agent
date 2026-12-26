package com.orderdesk.refunds;

/**
 * F15 rule 7 (invariant 5, U6-I4): a refund is approved by rule only when a model understood the
 * request with confidence, nothing is missing, and the amount is at most the limit. The first
 * reason that applies is recorded, in this order.
 */
public final class RefundApprovalRule {

  public static final String AUTO_APPROVER = "rule:refund-auto-limit";

  private RefundApprovalRule() {}

  public static InitialDecision decide(
      long amountBdt, Evidence evidence, String decidedBy, boolean lowConfidence, long autoApproveMaxBdt) {
    if (decidedBy == null || !decidedBy.startsWith("model:")) {
      return pending(ForcedReason.MODEL_DOWN);
    }
    if (lowConfidence) {
      return pending(ForcedReason.LOW_CONFIDENCE);
    }
    if (evidence != Evidence.NONE) {
      return pending(ForcedReason.EVIDENCE);
    }
    if (amountBdt > autoApproveMaxBdt) {
      return pending(ForcedReason.OVER_LIMIT);
    }
    return new InitialDecision(RefundState.APPROVED, null);
  }

  private static InitialDecision pending(ForcedReason reason) {
    return new InitialDecision(RefundState.PENDING_APPROVAL, reason);
  }
}
