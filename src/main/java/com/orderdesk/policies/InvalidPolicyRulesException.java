package com.orderdesk.policies;

import java.util.List;

/** Policy rules that cannot be accepted, with every reason found. */
public class InvalidPolicyRulesException extends RuntimeException {

  private final List<String> errors;

  public InvalidPolicyRulesException(List<String> errors) {
    super("Invalid policy rules: " + String.join("; ", errors));
    this.errors = List.copyOf(errors);
  }

  public List<String> errors() {
    return errors;
  }
}
