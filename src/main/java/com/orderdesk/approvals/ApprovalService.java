package com.orderdesk.approvals;

import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.core.errors.BadRequestException;
import com.orderdesk.core.errors.ConflictException;
import com.orderdesk.core.errors.ForbiddenException;
import com.orderdesk.core.errors.NotFoundException;
import com.orderdesk.core.security.Approver;
import com.orderdesk.core.security.ApproverDirectory;
import com.orderdesk.inbox.InboxRepository;
import com.orderdesk.refunds.Refund;
import com.orderdesk.refunds.RefundNotifications;
import com.orderdesk.refunds.RefundRepository;
import com.orderdesk.refunds.RefundState;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F16: approvers see and decide the pending refunds of their own tenants only. A decision is a
 * conditional update from PENDING_APPROVAL, so of two clicks at once exactly one wins (U6-I5).
 */
@Service
public class ApprovalService {

  static final int CONVERSATION_LINES = 10;
  private static final int MAX_REASON = 500;

  private final RefundRepository refunds;
  private final ApproverDirectory approvers;
  private final InboxRepository inbox;
  private final RefundNotifications notifications;
  private final AuditService audit;
  private final Clock clock;

  public ApprovalService(RefundRepository refunds, ApproverDirectory approvers, InboxRepository inbox,
      RefundNotifications notifications, AuditService audit, Clock clock) {
    this.refunds = refunds;
    this.approvers = approvers;
    this.inbox = inbox;
    this.notifications = notifications;
    this.audit = audit;
    this.clock = clock;
  }

  /** The pending refunds of one tenant; 403 when the approver may not approve it. */
  @Transactional(readOnly = true)
  public List<ApprovalItem> pending(String username, String tenant) {
    if (tenant == null || tenant.isBlank()) {
      throw new BadRequestException("The tenant query parameter is required.");
    }
    if (!approvers.mayApprove(username, tenant)) {
      throw new ForbiddenException("You may not approve refunds for this tenant.");
    }
    return refunds.pending(tenant).stream().map(this::item).toList();
  }

  /** The pending refunds of every tenant the approver may approve (the page). */
  @Transactional(readOnly = true)
  public List<ApprovalItem> pendingForApprover(String username) {
    Approver a = approver(username);
    List<ApprovalItem> items = new ArrayList<>();
    a.tenants().stream().sorted().forEach(t -> refunds.pending(t).forEach(p -> items.add(item(p))));
    return items;
  }

  @Transactional
  public DecisionResponse decide(String username, UUID refundId, DecisionRequest request) {
    String decision = request == null || request.decision() == null ? "" : request.decision().strip().toUpperCase();
    if (!decision.equals("APPROVE") && !decision.equals("REJECT")) {
      throw new BadRequestException("decision must be APPROVE or REJECT.");
    }
    String reason = request.reason() == null ? null : request.reason().strip();
    if (decision.equals("REJECT") && (reason == null || reason.isEmpty())) {
      throw new BadRequestException("A reason is required to reject a refund.");
    }
    if (reason != null && reason.length() > MAX_REASON) {
      throw new BadRequestException("The reason is longer than " + MAX_REASON + " characters.");
    }
    // Looked up in the approver's own tenants only: another tenant's refund looks the same as a missing one.
    Refund r = find(username, refundId).orElseThrow(() -> new NotFoundException("unknown refund"));
    RefundState to = decision.equals("APPROVE") ? RefundState.APPROVED : RefundState.REJECTED;
    Instant now = clock.instant();
    if (!refunds.decide(r.tenant(), r.id(), to, "human:" + username, reason, now)) {
      throw new ConflictException("The refund is no longer pending (current state: "
          + refunds.find(r.tenant(), r.id()).map(x -> x.state().name()).orElse("unknown") + ").");
    }
    Refund decided = refunds.find(r.tenant(), r.id()).orElseThrow();
    record(decided, to == RefundState.APPROVED ? "refund.approved" : "refund.rejected", username, reason, decision);
    if (to == RefundState.REJECTED) {
      notifications.send(decided, RefundNotifications.REJECTED, now);
    }
    return new DecisionResponse(decided.id(), decided.tenant(), decided.orderId(), decided.amountBdt(),
        decided.state().name(), decided.decidedBy());
  }

  private Optional<Refund> find(String username, UUID id) {
    return approvers.find(username).stream()
        .flatMap(a -> a.tenants().stream())
        .map(t -> refunds.find(t, id))
        .flatMap(Optional::stream)
        .findFirst();
  }

  private Approver approver(String username) {
    return approvers.find(username).orElseThrow(() -> new ForbiddenException("not an approver"));
  }

  private ApprovalItem item(RefundRepository.Pending p) {
    Refund r = p.refund();
    return new ApprovalItem(r.id(), r.tenant(), r.orderId(), p.item(), r.amountBdt(),
        r.reason() == null ? null : r.reason().name(), r.evidence().name(),
        r.forcedReason() == null ? null : r.forcedReason().name(), r.policyVersion(), r.requestedEventId(),
        inbox.recentMessages(r.tenant(), p.phoneE164(), CONVERSATION_LINES), r.createdAt());
  }

  private void record(Refund r, String action, String username, String reason, String decision) {
    Map<String, Object> inputs = new LinkedHashMap<>();
    inputs.put("orderIds", List.of(r.orderId()));
    inputs.put("refundIds", List.of(r.id().toString()));
    inputs.put("decision", decision);
    inputs.put("reason", reason);
    inputs.put("amountBdt", r.amountBdt());
    inputs.put("evidence", r.evidence().name());
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("state", r.state().name());
    output.put("decidedBy", r.decidedBy());
    audit.record(new AuditDraft(r.tenant(), ActorType.HUMAN, username, action, SubjectType.REFUND,
        r.id().toString(), inputs, output, r.policyVersion(), null, null, null));
  }
}
