package com.orderdesk.approvals;

import java.security.Principal;
import java.util.UUID;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** F16 page: the approver's pending refunds, one Approve / Reject form each (CSRF-protected). */
@Controller
public class ApprovalPageController {

  private final ApprovalService approvals;

  public ApprovalPageController(ApprovalService approvals) {
    this.approvals = approvals;
  }

  @GetMapping("/approvals")
  public String page(Principal principal, Model model) {
    return render(principal, model, null);
  }

  @PostMapping("/approvals/{refundId}/decision")
  public String decide(@PathVariable UUID refundId, @RequestParam(required = false) String decision,
      @RequestParam(required = false) String reason, Principal principal, Model model) {
    DecisionResponse done = approvals.decide(principal.getName(), refundId, new DecisionRequest(decision, reason));
    return render(principal, model, "Refund for " + done.orderId() + " is now " + done.state() + ".");
  }

  private String render(Principal principal, Model model, String message) {
    model.addAttribute("approver", principal.getName());
    model.addAttribute("items", approvals.pendingForApprover(principal.getName()));
    model.addAttribute("message", message);
    return "approvals";
  }
}
