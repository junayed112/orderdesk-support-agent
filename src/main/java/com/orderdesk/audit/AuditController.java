package com.orderdesk.audit;

import com.orderdesk.core.errors.BadRequestException;
import com.orderdesk.core.errors.NotFoundException;
import com.orderdesk.core.tenant.TenantDirectory;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /admin/audit}: read the audit log of one tenant (admin token required). */
@RestController
public class AuditController {

  private final AuditService audit;
  private final TenantDirectory tenants;

  public AuditController(AuditService audit, TenantDirectory tenants) {
    this.audit = audit;
    this.tenants = tenants;
  }

  public record AuditPage(String tenant, int count, List<AuditEntry> entries) {}

  @GetMapping("/admin/audit")
  public AuditPage find(
      @RequestParam(required = false) String tenant,
      @RequestParam(required = false) String eventId,
      @RequestParam(required = false) String orderId,
      @RequestParam(required = false) String refundId,
      @RequestParam(required = false) String from,
      @RequestParam(required = false) String to,
      @RequestParam(required = false) String limit) {
    if (tenant == null || tenant.isBlank()) {
      throw new BadRequestException("tenant is required");
    }
    if (!tenants.exists(tenant)) {
      throw new NotFoundException("unknown tenant");
    }
    AuditQuery query;
    try {
      query =
          new AuditQuery(
              tenant, eventId, orderId, refundId,
              parseTime(from, "from"), parseTime(to, "to"), parseLimit(limit));
    } catch (IllegalArgumentException e) {
      throw new BadRequestException(e.getMessage());
    }
    List<AuditEntry> entries = audit.find(query);
    return new AuditPage(tenant, entries.size(), entries);
  }

  private static Instant parseTime(String value, String name) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return OffsetDateTime.parse(value).toInstant();
    } catch (DateTimeParseException e) {
      throw new BadRequestException(name + " must be ISO-8601 with an offset, e.g. 2026-12-21T10:00:00+06:00");
    }
  }

  private static int parseLimit(String value) {
    if (value == null || value.isBlank()) {
      return AuditQuery.DEFAULT_LIMIT;
    }
    try {
      return Integer.parseInt(value.trim());
    } catch (NumberFormatException e) {
      throw new BadRequestException("limit must be a number between 1 and " + AuditQuery.MAX_LIMIT);
    }
  }
}
