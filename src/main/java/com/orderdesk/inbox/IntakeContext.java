package com.orderdesk.inbox;

import com.orderdesk.agent.Understanding;
import com.orderdesk.scope.CustomerScope;
import java.time.Instant;

/**
 * Everything a handler may use for one event: the event, its arrival, the customer's scope and the
 * checked understanding of the message (F09, computed before the turn).
 */
public record IntakeContext(
    InboundEvent event,
    Arrival arrival,
    int previousLastSeq,
    CustomerScope scope,
    Instant receivedAt,
    Understanding understanding) {

  /** A stale event may answer, but never cancel, change an address or refund (U3-I4). */
  public boolean mayChangeState() {
    return arrival == Arrival.IN_ORDER;
  }
}
