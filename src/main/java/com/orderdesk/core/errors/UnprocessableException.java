package com.orderdesk.core.errors;

/** Well-formed request whose content cannot be accepted; maps to {@code 422} problem+json. */
public class UnprocessableException extends RuntimeException {
  public UnprocessableException(String message) {
    super(message);
  }

  public UnprocessableException(String message, Throwable cause) {
    super(message, cause);
  }
}
