package com.orderdesk.handover;

import com.orderdesk.core.errors.BadRequestException;
import com.orderdesk.core.tenant.TenantDirectory;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F14 admin API, behind {@code ADMIN_TOKEN} like every {@code /admin} path. */
@RestController
@RequestMapping("/admin/handovers")
public class HandoverAdminController {

  private final HandoverService handovers;
  private final TenantDirectory tenants;
  private final int maxLimit;

  public HandoverAdminController(HandoverService handovers, TenantDirectory tenants,
      @Value("${orderdesk.handover.admin-list-limit:200}") int maxLimit) {
    this.handovers = handovers;
    this.tenants = tenants;
    this.maxLimit = maxLimit;
  }

  public record CloseRequest(String note) {}

  @GetMapping
  public List<Handover> list(
      @RequestParam(required = false) String tenant,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Integer limit) {
    requireTenant(tenant);
    HandoverStatus wanted = null;
    if (status != null && !status.isBlank()) {
      try {
        wanted = HandoverStatus.valueOf(status.strip().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException e) {
        throw new BadRequestException("status must be OPEN or CLOSED.");
      }
    }
    int n = limit == null ? maxLimit : Math.max(1, Math.min(limit, maxLimit));
    return handovers.list(tenant, wanted, n);
  }

  @PostMapping("/{id}/close")
  public Handover close(
      @PathVariable UUID id,
      @RequestParam(required = false) String tenant,
      @RequestBody(required = false) CloseRequest request) {
    requireTenant(tenant);
    return handovers.close(tenant, id, "admin", request == null ? null : request.note());
  }

  private void requireTenant(String tenant) {
    if (tenant == null || tenant.isBlank() || !tenants.exists(tenant)) {
      throw new BadRequestException("A known tenant is required.");
    }
  }
}
