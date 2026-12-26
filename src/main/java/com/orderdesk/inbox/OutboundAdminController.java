package com.orderdesk.inbox;

import com.orderdesk.core.errors.BadRequestException;
import com.orderdesk.core.tenant.TenantDirectory;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /admin/outbound?tenant=}: the messages the customers of one tenant would receive (U6 Q10). */
@RestController
public class OutboundAdminController {

  private static final int LIMIT = 200;

  private final OutboundMessageRepository messages;
  private final TenantDirectory tenants;

  public OutboundAdminController(OutboundMessageRepository messages, TenantDirectory tenants) {
    this.messages = messages;
    this.tenants = tenants;
  }

  @GetMapping("/admin/outbound")
  public List<OutboundMessage> list(@RequestParam(required = false) String tenant) {
    if (tenant == null || !tenants.exists(tenant)) {
      throw new BadRequestException("A known tenant is required.");
    }
    return messages.list(tenant, LIMIT);
  }
}
