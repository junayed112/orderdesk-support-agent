package com.orderdesk.orders;

import java.util.List;

/** What the cleaner produced: the orders to import, the issues to report, and the counts. */
public record CleaningResult(List<Order> orders, List<ImportIssue> issues, CleaningCounts counts) {

  public CleaningResult {
    orders = List.copyOf(orders);
    issues = List.copyOf(issues);
  }
}
