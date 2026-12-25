package com.orderdesk.inbox;

/** State of an inbound event row: being processed (under a lease) or done. */
public enum ProcessingState {
  PROCESSING,
  DONE
}
