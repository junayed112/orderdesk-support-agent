package com.orderdesk.orders;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The JSON of {@code POST /admin/orders/import} and {@code GET /admin/orders/cleaning-report}. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ImportSummary(
    UUID importId,
    String source,
    String sha256,
    Instant startedAt,
    ImportStatus status,
    String error,
    CleaningCounts counts,
    List<Issue> issues) {

  /** One reported row; the raw text stays in the database. */
  public record Issue(
      int line, String tenant, String orderId, IssueOutcome outcome, String reason) {}
}
