package com.orderdesk.refunds;

/** Why a refund waits for a person instead of being approved by rule (U6-I4). */
public enum ForcedReason {
  /** More than the auto-approve limit (strictly greater than BDT 2,000). */
  OVER_LIMIT,
  /** Evidence is missing ({@link Evidence} other than NONE). */
  EVIDENCE,
  /** The request was understood by the keyword rules, not a model (U6 Q1). */
  MODEL_DOWN,
  /** The model was not sure enough (U6 Q1). */
  LOW_CONFIDENCE
}
