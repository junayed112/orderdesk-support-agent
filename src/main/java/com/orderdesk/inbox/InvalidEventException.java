package com.orderdesk.inbox;

import java.util.List;

/** A webhook body that cannot be accepted (422); each error starts with the field name. */
public class InvalidEventException extends RuntimeException {

  private final List<String> errors;

  public InvalidEventException(List<String> errors) {
    super("Invalid event: " + String.join("; ", errors));
    this.errors = List.copyOf(errors);
  }

  public List<String> errors() {
    return errors;
  }
}
