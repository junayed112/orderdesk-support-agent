package com.orderdesk.inbox;

/**
 * Where an event stands in its conversation. {@code IN_ORDER}: its seq is higher than every seq
 * handled so far. {@code STALE}: a message at this position or later was already handled (a lower
 * or an equal seq). A stale event never runs a state-changing action.
 */
public enum Arrival {
  IN_ORDER,
  STALE;

  public static Arrival of(int seq, int lastSeq) {
    return seq > lastSeq ? IN_ORDER : STALE;
  }

  /** {@code last_seq} never decreases. */
  public static int nextLastSeq(int seq, int lastSeq) {
    return Math.max(seq, lastSeq);
  }
}
