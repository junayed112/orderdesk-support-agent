package com.orderdesk.inbox;

/** U7 / F19: the message's total time budget ran out before anything was decided. */
public class BudgetExceededException extends RuntimeException {

  public BudgetExceededException(String message) {
    super(message);
  }
}
