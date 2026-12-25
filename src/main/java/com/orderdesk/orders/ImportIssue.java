package com.orderdesk.orders;

/** A row the import fixed, rejected or could not decide, with its file line (header = 1). */
public record ImportIssue(
    int line, String tenant, String orderId, String raw, IssueOutcome outcome, String reason) {

  /** {@code line 186 ORD-2003 greenleaf FIXED phone 01711-000001 -> +8801711000001} */
  public String reportLine() {
    return "line " + line + " " + orderId + " " + tenant + " " + outcome + " " + reason;
  }
}
