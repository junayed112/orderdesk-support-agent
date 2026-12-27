package com.orderdesk.payments;

/** {@code GET /refunds} gave no usable answer: whether the money moved is unknown, so nothing is sent. */
public class ReconcileException extends RuntimeException {

  public ReconcileException(String message) {
    super(message);
  }
}
