package com.orderdesk.core.errors;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;

/** Database errors that may succeed on retry (connection lost, timeout, deadlock). */
public final class DatabaseFailures {

  private DatabaseFailures() {}

  public static boolean isTransient(Throwable error) {
    for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
      if (t instanceof DataAccessResourceFailureException
          || t instanceof CannotCreateTransactionException
          || t instanceof TransientDataAccessException
          || t instanceof RecoverableDataAccessException) {
        return true;
      }
    }
    return false;
  }
}
