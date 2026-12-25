package com.orderdesk.inbox;

/** The {@code status} of a webhook response. */
public enum EventStatus {
  PROCESSED,
  DUPLICATE,
  SUPERSEDED,
  FAILED_SAFE,
  PROCESSING
}
