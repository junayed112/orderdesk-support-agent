package com.orderdesk.core.errors;

/** The request conflicts with the current state; maps to {@code 409} problem+json. */
public class ConflictException extends RuntimeException {
  public ConflictException(String message) {
    super(message);
  }
}
