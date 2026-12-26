package com.orderdesk.refunds;

import com.orderdesk.actions.ActionDecision;
import com.orderdesk.agent.Fact;
import com.orderdesk.agent.ReplyKind;
import com.orderdesk.agent.Understanding;
import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.handover.HandoverReason;
import com.orderdesk.inbox.ActionOutcome;
import com.orderdesk.inbox.ActionResult;
import com.orderdesk.inbox.ActionType;
import com.orderdesk.inbox.EventStatus;
import com.orderdesk.inbox.IntakeContext;
import com.orderdesk.orders.Order;
import com.orderdesk.policies.PolicyRules;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * F15 inside the conversation turn (the caller's transaction): rules 1-7 of the plan, in code. The
 * model gave intent, order and reason only (invariant 3); the refund row, its audit rows and the
 * stored decision commit together.
 */
@Component
public class RefundRequestAction {

  /**
   * What the request led to: a decision to report, or a person to hand over to (then {@code
   * decision} is null and the caller opens or notes the handover).
   */
  public record Result(ActionDecision decision, HandoverReason handover) {}

  private final RefundRepository refunds;
  private final AuditService audit;
  private final RefundsProperties properties;
  private final Clock clock;
  private final ZoneId zone;

  public RefundRequestAction(RefundRepository refunds, AuditService audit, RefundsProperties properties, Clock clock,
      ZoneId businessZone) {
    this.refunds = refunds;
    this.audit = audit;
    this.properties = properties;
    this.clock = clock;
    this.zone = businessZone;
  }

  /** Rule 1: the order already has a refund; its state is reported, nothing new happens. */
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<ActionDecision> existing(IntakeContext ctx, Order order) {
    Optional<Refund> found = refunds.findByOrder(order.tenant(), order.orderId());
    found.ifPresent(r -> auditAction(ctx, order, outcome(r.state()), "existing", r.id()));
    return found.map(r -> new ActionDecision(
        new ActionResult(ActionType.REFUND_REQUEST, order.orderId(), outcome(r.state()), r.id().toString()),
        ReplyKind.REFUND_STATUS, List.of(new Fact("refund", Map.of("status", r.state().name()), List.of())), null,
        EventStatus.PROCESSED));
  }

  /** Rules 2-7 for an order with no refund yet. */
  @Transactional(propagation = Propagation.MANDATORY)
  public Result request(IntakeContext ctx, Order order) {
    Understanding u = ctx.understanding();
    PolicyRules rules = ctx.scope().policy() == null ? null : ctx.scope().policy().rules();
    Instant now = clock.instant();

    Eligibility e = RefundEligibility.decide(order, rules, u.value().reason(), now, zone);
    if (e.verdict() == RefundVerdict.ELIGIBLE && PartialAmount.asked(ctx.event().text(), order.totalBdt())) {
      e = Eligibility.of(RefundVerdict.PARTIAL_AMOUNT);
    }
    switch (e.verdict()) {
      case NOT_DELIVERED -> {
        auditAction(ctx, order, ActionOutcome.REFUSED, e.verdict().name(), null);
        return new Result(new ActionDecision(
            new ActionResult(ActionType.REFUND_REQUEST, order.orderId(), ActionOutcome.REFUSED, null),
            ReplyKind.REFUND_NOT_DELIVERED,
            List.of(new Fact("refundNotDelivered", Map.of("status", order.status().name()), List.of())), null,
            EventStatus.PROCESSED), null);
      }
      case REFUSED -> {
        auditAction(ctx, order, ActionOutcome.REFUSED, e.verdict().name(), null);
        return new Result(new ActionDecision(
            new ActionResult(ActionType.REFUND_REQUEST, order.orderId(), ActionOutcome.REFUSED, null),
            ReplyKind.REFUND_REFUSED, List.of(new Fact("refundRefused", Map.of("reason", "FOOD"), List.of())), null,
            EventStatus.PROCESSED), null);
      }
      case UNDECIDED_ORDER -> {
        auditAction(ctx, order, ActionOutcome.HANDED_OVER, e.verdict().name(), null);
        return new Result(null, HandoverReason.UNDECIDED_ORDER);
      }
      case ELIGIBLE -> {
        return new Result(create(ctx, order, e.evidence(), now), null);
      }
      default -> { // NOT_COVERED, WINDOW_UNPROVEN, CANCELLED_ORDER, PARTIAL_AMOUNT: a person decides
        auditAction(ctx, order, ActionOutcome.HANDED_OVER, e.verdict().name(), null);
        return new Result(null, HandoverReason.POLICY_NOT_COVERED);
      }
    }
  }

  private ActionDecision create(IntakeContext ctx, Order order, Evidence evidence, Instant now) {
    Understanding u = ctx.understanding();
    InitialDecision start = RefundApprovalRule.decide(order.totalBdt(), evidence, u.decidedBy(), u.lowConfidence(),
        properties.autoApproveMaxBdt());
    boolean approved = start.state() == RefundState.APPROVED;
    String policy = ctx.scope().policy().label();
    Refund draft = new Refund(UUID.randomUUID(), order.tenant(), order.orderId(), order.totalBdt(),
        u.value().reason(), evidence, start.forcedReason(), start.state(),
        Refund.keyFor(order.tenant(), order.orderId()), ctx.event().eventId(), policy,
        approved ? RefundApprovalRule.AUTO_APPROVER : null, approved ? now : null, null, null, 0,
        approved ? now : null, null, null, null, now, now, 0);
    Refund stored = refunds.createIfAbsent(draft);
    if (!stored.id().equals(draft.id())) {
      // A concurrent request created it first (U6-I1): report that one (rule 1).
      auditAction(ctx, order, outcome(stored.state()), "existing", stored.id());
      return new ActionDecision(
          new ActionResult(ActionType.REFUND_REQUEST, order.orderId(), outcome(stored.state()), stored.id().toString()),
          ReplyKind.REFUND_STATUS, List.of(new Fact("refund", Map.of("status", stored.state().name()), List.of())),
          null, EventStatus.PROCESSED);
    }
    ActionOutcome result = approved ? ActionOutcome.APPROVED : ActionOutcome.PENDING_APPROVAL;
    auditAction(ctx, order, result, "eligible", stored.id());
    auditRefund(ctx, stored, "refund.requested", ActorType.RULE, "rule:refund-request");
    if (approved) {
      auditRefund(ctx, stored, "refund.approved", ActorType.RULE, RefundApprovalRule.AUTO_APPROVER);
    }
    Map<String, String> params = approved ? Map.of() : Map.of("reason", evidence.name());
    return new ActionDecision(
        new ActionResult(ActionType.REFUND_REQUEST, order.orderId(), result, stored.id().toString()),
        approved ? ReplyKind.REFUND_APPROVED : ReplyKind.REFUND_PENDING,
        List.of(new Fact("refund", params, List.of())), null, EventStatus.PROCESSED);
  }

  /** What a refund's state means as a webhook action result (a repeat request). */
  static ActionOutcome outcome(RefundState state) {
    return switch (state) {
      case PENDING_APPROVAL -> ActionOutcome.PENDING_APPROVAL;
      case APPROVED, SENDING -> ActionOutcome.APPROVED;
      case REJECTED -> ActionOutcome.REFUSED;
      case SUCCEEDED -> ActionOutcome.DONE;
      case FAILED -> ActionOutcome.HANDED_OVER;
    };
  }

  private void auditAction(IntakeContext ctx, Order order, ActionOutcome result, String rule, UUID refundId) {
    Map<String, Object> inputs = new LinkedHashMap<>();
    inputs.put("eventIds", List.of(ctx.event().eventId()));
    inputs.put("orderIds", List.of(order.orderId()));
    if (refundId != null) {
      inputs.put("refundIds", List.of(refundId.toString()));
    }
    inputs.put("intent", ctx.understanding().value().intent().name());
    inputs.put("reason", ctx.understanding().value().reason() == null ? null : ctx.understanding().value().reason().name());
    inputs.put("decidedBy", ctx.understanding().decidedBy());
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("result", result.name());
    output.put("statusBefore", order.status().name());
    output.put("rule", rule);
    audit.record(new AuditDraft(order.tenant(), ActorType.RULE, "rule:refund_request", "action.refund_request",
        SubjectType.ORDER, order.orderId(), inputs, output, policyLabel(ctx), null, null, null));
  }

  private void auditRefund(IntakeContext ctx, Refund r, String action, ActorType actor, String actorId) {
    Map<String, Object> inputs = new LinkedHashMap<>();
    inputs.put("eventIds", List.of(ctx.event().eventId()));
    inputs.put("orderIds", List.of(r.orderId()));
    inputs.put("refundIds", List.of(r.id().toString()));
    inputs.put("decidedBy", ctx.understanding().decidedBy());
    inputs.put("lowConfidence", ctx.understanding().lowConfidence());
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("state", r.state().name());
    output.put("amountBdt", r.amountBdt());
    output.put("evidence", r.evidence().name());
    output.put("forcedReason", r.forcedReason() == null ? null : r.forcedReason().name());
    output.put("limitBdt", properties.autoApproveMaxBdt());
    audit.record(new AuditDraft(r.tenant(), actor, actorId, action, SubjectType.REFUND, r.id().toString(), inputs,
        output, r.policyVersion(), null, null, null));
  }

  private static String policyLabel(IntakeContext ctx) {
    return ctx.scope().policy() == null ? null : ctx.scope().policy().label();
  }
}
