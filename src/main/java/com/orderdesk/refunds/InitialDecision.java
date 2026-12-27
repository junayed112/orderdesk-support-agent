package com.orderdesk.refunds;

/** The state a new refund starts in, and why a person must approve it (null when approved by rule). */
public record InitialDecision(RefundState state, ForcedReason forcedReason) {}
