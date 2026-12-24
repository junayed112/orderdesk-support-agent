package com.orderdesk.core.errors;

/** A missing resource that maps to {@code 404} problem+json. */
public class NotFoundException extends RuntimeException {
  public NotFoundException(String message) {
    super(message);
  }
}
