package com.orderdesk.refunds;

/** The verdict on a refund request, and the evidence an eligible one still needs. */
public record Eligibility(RefundVerdict verdict, Evidence evidence) {

  static Eligibility of(RefundVerdict verdict) {
    return new Eligibility(verdict, Evidence.NONE);
  }
}
