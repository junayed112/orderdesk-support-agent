package com.orderdesk.audit;

import java.time.Instant;

/** Filters for reading the audit log. {@code tenant} is always required (invariant 1). */
public record AuditQuery(
    String tenant,
    String eventId,
    String orderId,
    String refundId,
    Instant from,
    Instant to,
    int limit) {

  public static final int DEFAULT_LIMIT = 100;
  public static final int MAX_LIMIT = 500;

  public AuditQuery {
    if (tenant == null || tenant.isBlank()) {
      throw new IllegalArgumentException("tenant is required");
    }
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
    }
    if (from != null && to != null && !from.isBefore(to)) {
      throw new IllegalArgumentException("from must be before to");
    }
    eventId = blankToNull(eventId);
    orderId = blankToNull(orderId);
    refundId = blankToNull(refundId);
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }
}
