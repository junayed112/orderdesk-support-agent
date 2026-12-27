package com.orderdesk.approvals;

import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F16 API (HTTP Basic, approvers only). */
@RestController
public class ApprovalController {

  private final ApprovalService approvals;

  public ApprovalController(ApprovalService approvals) {
    this.approvals = approvals;
  }

  @GetMapping("/api/approvals")
  public List<ApprovalItem> pending(@RequestParam(required = false) String tenant, Principal principal) {
    return approvals.pending(principal.getName(), tenant);
  }

  @PostMapping("/api/approvals/{refundId}/decision")
  public DecisionResponse decide(@PathVariable UUID refundId, @RequestBody(required = false) DecisionRequest body,
      Principal principal) {
    return approvals.decide(principal.getName(), refundId, body);
  }
}
