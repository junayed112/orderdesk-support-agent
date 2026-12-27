package com.orderdesk.payments;

/** The outcome of one {@code POST /refund}, as the worker acts on it (F17 rule 4). */
public sealed interface SendResult {

  /** HTTP status, or null when no answer came (timeout, connection error, open circuit). */
  Integer status();

  /** Short text for the audit row and {@code last_error}. */
  String detail();

  /** 200: the money moved; the provider's refund id. */
  record Paid(Integer status, String detail, String refundId) implements SendResult {}

  /** 429, 5xx, timeout, connection error, open circuit: maybe paid, so reconcile before resending. */
  record Retry(Integer status, String detail) implements SendResult {}

  /** 409 or another 4xx: never resent; a person takes over. */
  record Fatal(Integer status, String detail) implements SendResult {}
}
