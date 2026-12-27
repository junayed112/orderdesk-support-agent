package com.orderdesk.core.health;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Body of {@code GET /health}. {@code tenants} is left out when the database is down. {@code faults}
 * lists the injected faults (F19), empty in normal operation.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HealthReport(String status, String db, String payments, Integer tenants, List<String> faults) {

  public static final String OK = "ok";
  public static final String DEGRADED = "degraded";
  public static final String DOWN = "down";

  static HealthReport of(Integer tenantCount, boolean paymentsReachable, List<String> faults) {
    String payments = paymentsReachable ? "reachable" : "unreachable";
    if (tenantCount == null) {
      return new HealthReport(DOWN, "unreachable", payments, null, faults);
    }
    return new HealthReport(paymentsReachable ? OK : DEGRADED, "connected", payments, tenantCount, faults);
  }
}
