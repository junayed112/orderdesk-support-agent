package com.orderdesk.core.errors;

/** A client error that maps to {@code 400} problem+json. */
public class BadRequestException extends RuntimeException {
  public BadRequestException(String message) {
    super(message);
  }
}
