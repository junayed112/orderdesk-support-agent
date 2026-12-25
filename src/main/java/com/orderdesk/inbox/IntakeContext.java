package com.orderdesk.inbox;

import com.orderdesk.scope.CustomerScope;
import java.time.Instant;

/** Everything a handler may use for one event: the event, its arrival and the customer's scope. */
public record IntakeContext(
    InboundEvent event,
    Arrival arrival,
    int previousLastSeq,
    CustomerScope scope,
    Instant receivedAt) {

  /** A stale event may answer, but never cancel, change an address or refund (U3-I4). */
  public boolean mayChangeState() {
    return arrival == Arrival.IN_ORDER;
  }
}
