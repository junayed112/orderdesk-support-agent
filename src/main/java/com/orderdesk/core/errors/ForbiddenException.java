package com.orderdesk.core.errors;

/** The caller is known but may not act for this tenant: {@code 403} problem+json. */
public class ForbiddenException extends RuntimeException {
  public ForbiddenException(String message) {
    super(message);
  }
}
