package com.orderdesk.inbox;

import org.springframework.dao.DataAccessException;

/** U7 / F19: why a message ended {@code FAILED_SAFE}; the {@code fault} of {@code event.failed_safe}. */
public enum FailureCause {
  /** The total time budget ran out before the decision (U7-I1). */
  BUDGET_EXCEEDED,
  /** A database error that was not transient (a transient one answers 503 instead, U7 Q3). */
  DATABASE,
  /** Any other error while processing. */
  INTERNAL;

  public static FailureCause of(Throwable cause) {
    for (Throwable t = cause; t != null; t = t.getCause()) {
      if (t instanceof BudgetExceededException) {
        return BUDGET_EXCEEDED;
      }
      if (t instanceof DataAccessException || t instanceof java.sql.SQLException) {
        return DATABASE;
      }
    }
    return INTERNAL;
  }
}
