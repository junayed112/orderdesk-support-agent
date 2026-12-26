package com.orderdesk.actions;

import com.orderdesk.agent.Fact;
import com.orderdesk.agent.Intent;
import com.orderdesk.agent.MessageUnderstanding;
import com.orderdesk.agent.ReplyKind;
import com.orderdesk.agent.Understanding;
import com.orderdesk.audit.ActorType;
import com.orderdesk.audit.AuditDraft;
import com.orderdesk.audit.AuditService;
import com.orderdesk.audit.SubjectType;
import com.orderdesk.handover.Handover;
import com.orderdesk.handover.HandoverOutcome;
import com.orderdesk.handover.HandoverReason;
import com.orderdesk.handover.HandoverService;
import com.orderdesk.handover.HandoverRepository;
import com.orderdesk.inbox.ActionOutcome;
import com.orderdesk.inbox.ActionResult;
import com.orderdesk.inbox.ActionType;
import com.orderdesk.inbox.EventStatus;
import com.orderdesk.inbox.InboundEvent;
import com.orderdesk.inbox.IntakeContext;
import com.orderdesk.orders.Order;
import com.orderdesk.orders.OrderActionRepository;
import com.orderdesk.policies.PolicyRules;
import com.orderdesk.refunds.RefundRequestAction;
import com.orderdesk.scope.CustomerScope;
import com.orderdesk.scope.ScopeService;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * F11–F14 inside the conversation turn: code decides every action from the order status and the
 * policy in force (U5-I2), behind the gates of U5-I3. The order change, the handover, the audit rows
 * and the stored decision commit in one transaction (U5-I5).
 */
@Service
public class ActionService implements CustomerActions {

  private final ScopeService scopes;
  private final OrderActionRepository orderActions;
  private final HandoverService handovers;
  private final HandoverRepository handoverRows;
  private final SupersededCheck superseded;
  private final AuditService audit;
  private final RefundRequestAction refunds;
  private final Clock clock;

  public ActionService(ScopeService scopes, OrderActionRepository orderActions, HandoverService handovers,
      HandoverRepository handoverRows, SupersededCheck superseded, AuditService audit, RefundRequestAction refunds,
      Clock clock) {
    this.scopes = scopes;
    this.orderActions = orderActions;
    this.handovers = handovers;
    this.handoverRows = handoverRows;
    this.superseded = superseded;
    this.audit = audit;
    this.refunds = refunds;
    this.clock = clock;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<ActionDecision> act(IntakeContext ctx) {
    Understanding u = ctx.understanding();
    MessageUnderstanding m = u.value();
    Intent intent = m.intent();
    InboundEvent e = ctx.event();
    CustomerScope scope = ctx.scope();
    Optional<Handover> open = handoverRows.findOpen(e.tenant(), e.fromE164());

    if (intent == Intent.HANDOVER) {
      return Optional.of(handover(ctx, HandoverReason.CUSTOMER_ASKED, ActionType.HANDOVER, null));
    }
    if (!intent.aboutAnOrder() || u.needsOrderChoice() || scope.orders().isEmpty()) {
      return Optional.empty();
    }
    Optional<Order> found = scope.findOrder(m.orderId());
    if (found.isEmpty()) {
      return Optional.empty();
    }
    Order order = found.get();
    ActionType type = type(intent);

    // U6 rule 1: a refund the order already has is reported (read-only), even for a late message.
    if (intent == Intent.REFUND_REQUEST) {
      Optional<ActionDecision> existing = refunds.existing(ctx, order);
      if (existing.isPresent()) {
        return existing;
      }
    }

    // After the no-orders and which-order checks (code review U5 #6): a late message about a known
    // order is superseded by a later action on it, or goes to a person.
    if (!ctx.mayChangeState() && intent.changesState()) {
      if (superseded.laterEventActedOn(e.tenant(), e.fromE164(), e.seq(), e.eventId(), order.orderId())) {
        return Optional.of(new ActionDecision(null, ReplyKind.SUPERSEDED_NOTED, List.of(), null,
            EventStatus.SUPERSEDED));
      }
      return Optional.of(handover(ctx, HandoverReason.LATE_MESSAGE, ActionType.HANDOVER, null));
    }

    if (intent == Intent.ORDER_LOOKUP) {
      ActionDecision d = LookupAction.decide(order, scope);
      auditAction(ctx, type, order, d.action().result(), d.handover() == null ? "lookup" : "order.undecided", false);
      if (d.handover() != null) {
        handovers.openOrNote(e.tenant(), e.fromE164(), d.handover(), e.eventId(), e.text(), now(), policyLabel(ctx));
      }
      return Optional.of(d);
    }

    if (intent == Intent.REFUND_REQUEST) {
      return Optional.of(refund(ctx, order, open));
    }

    Optional<ActionGate> gate = ActionGates.check(u, open.isPresent());
    if (gate.isPresent()) {
      auditAction(ctx, type, order, ActionOutcome.HANDED_OVER, "gate." + gate.get().name(), false);
      HandoverReason reason = gate.get().reason() != null ? gate.get().reason() : open.get().reason();
      return Optional.of(handover(ctx, reason, type, order.orderId()));
    }
    return switch (intent) {
      case CANCEL -> Optional.of(cancel(ctx, order, false));
      case ADDRESS_CHANGE -> Optional.of(changeAddress(ctx, order, false));
      default -> Optional.empty();
    };
  }

  private ActionDecision cancel(IntakeContext ctx, Order order, boolean raced) {
    ActionVerdict verdict = CancelPolicy.decide(order, rules(ctx));
    String id = order.orderId();
    switch (verdict) {
      case ALLOWED -> {
        if (orderActions.cancelIfStatus(order.tenant(), id, order.status(), now()) == 1) {
          auditAction(ctx, ActionType.CANCEL, order, ActionOutcome.DONE, "cancel.allowed", raced);
          auditChange(ctx, "order.status_changed", id, order.status().name(), "CANCELLED");
          return done(ActionType.CANCEL, id, ReplyKind.CANCEL_DONE, List.of());
        }
        return retry(ctx, order, raced, true);
      }
      case ALREADY_DONE -> {
        auditAction(ctx, ActionType.CANCEL, order, ActionOutcome.DONE, "cancel.already", raced);
        return done(ActionType.CANCEL, id, ReplyKind.CANCEL_DONE, List.of());
      }
      case REFUSED -> {
        auditAction(ctx, ActionType.CANCEL, order, ActionOutcome.REFUSED, "cancel.status", raced);
        return new ActionDecision(new ActionResult(ActionType.CANCEL, id, ActionOutcome.REFUSED, null),
            ReplyKind.CANCEL_REFUSED, List.of(statusFact("cancelRefused", order)), null, EventStatus.PROCESSED);
      }
      default -> {
        return policyGap(ctx, ActionType.CANCEL, order, verdict, raced);
      }
    }
  }

  private ActionDecision changeAddress(IntakeContext ctx, Order order, boolean raced) {
    String newAddress = ctx.understanding().value().newAddress();
    ActionVerdict verdict = AddressChangePolicy.decide(order, rules(ctx), newAddress, ctx.event().text());
    String id = order.orderId();
    switch (verdict) {
      case ALLOWED -> {
        String address = newAddress.strip();
        if (orderActions.changeAddressIfStatus(order.tenant(), id, order.status(), address, now()) == 1) {
          auditAction(ctx, ActionType.ADDRESS_CHANGE, order, ActionOutcome.DONE, "address.allowed", raced);
          auditChange(ctx, "order.address_changed", id, order.deliveryAddress(), address);
          return done(ActionType.ADDRESS_CHANGE, id, ReplyKind.ADDRESS_CHANGED,
              List.of(new Fact("addressChanged", Map.of("address", address), List.of())));
        }
        return retry(ctx, order, raced, false);
      }
      case REFUSED -> {
        auditAction(ctx, ActionType.ADDRESS_CHANGE, order, ActionOutcome.REFUSED, "address.status", raced);
        return new ActionDecision(new ActionResult(ActionType.ADDRESS_CHANGE, id, ActionOutcome.REFUSED, null),
            ReplyKind.ADDRESS_REFUSED, List.of(statusFact("addressRefused", order)), null, EventStatus.PROCESSED);
      }
      case NEEDS_INFO -> {
        auditAction(ctx, ActionType.ADDRESS_CHANGE, order, ActionOutcome.NEEDS_INFO, "address.missing", raced);
        return new ActionDecision(new ActionResult(ActionType.ADDRESS_CHANGE, id, ActionOutcome.NEEDS_INFO, null),
            ReplyKind.ADDRESS_NEEDED, List.of(), null, EventStatus.PROCESSED);
      }
      default -> {
        return policyGap(ctx, ActionType.ADDRESS_CHANGE, order, verdict, raced);
      }
    }
  }

  /**
   * U6: a person who already has the conversation gets a note. Otherwise the refund rules decide;
   * a request from the keyword rules or with low confidence still creates the refund, but it always
   * waits for a person (U6 Q1), so it skips U5's model-down and low-confidence gates.
   */
  private ActionDecision refund(IntakeContext ctx, Order order, Optional<Handover> open) {
    if (open.isPresent()) {
      auditAction(ctx, ActionType.REFUND_REQUEST, order, ActionOutcome.HANDED_OVER, "gate.HANDOVER_OPEN", false);
      return handover(ctx, open.get().reason(), ActionType.REFUND_REQUEST, order.orderId());
    }
    RefundRequestAction.Result r = refunds.request(ctx, order);
    if (r.handover() == null) {
      return r.decision();
    }
    ActionDecision d = handover(ctx, r.handover(), ActionType.REFUND_REQUEST, order.orderId());
    if (r.handover() == HandoverReason.UNDECIDED_ORDER) {
      return new ActionDecision(d.action(), ReplyKind.ORDER_UNCONFIRMED, List.of(), r.handover(), d.status());
    }
    return d;
  }

  /** The status changed between our read and our update: decide once more on the fresh row. */
  private ActionDecision retry(IntakeContext ctx, Order stale, boolean raced, boolean cancel) {
    Optional<Order> fresh = scopes.reloadOrder(ctx.scope(), stale.orderId());
    if (raced || fresh.isEmpty()) {
      ActionType type = cancel ? ActionType.CANCEL : ActionType.ADDRESS_CHANGE;
      return policyGap(ctx, type, stale, ActionVerdict.UNDECIDED_ORDER, true);
    }
    return cancel ? cancel(ctx, fresh.get(), true) : changeAddress(ctx, fresh.get(), true);
  }

  /** No rule, or untrustworthy order data: a person decides (invariant 7). */
  private ActionDecision policyGap(IntakeContext ctx, ActionType type, Order order, ActionVerdict verdict,
      boolean raced) {
    HandoverReason reason = verdict == ActionVerdict.NOT_COVERED
        ? HandoverReason.POLICY_NOT_COVERED : HandoverReason.UNDECIDED_ORDER;
    auditAction(ctx, type, order, ActionOutcome.HANDED_OVER,
        verdict == ActionVerdict.NOT_COVERED ? "policy.missing" : "order.undecided", raced);
    ActionDecision d = handover(ctx, reason, type, order.orderId());
    if (reason == HandoverReason.UNDECIDED_ORDER) {
      return new ActionDecision(d.action(), ReplyKind.ORDER_UNCONFIRMED, List.of(), reason, d.status());
    }
    return d;
  }

  private ActionDecision handover(IntakeContext ctx, HandoverReason reason, ActionType type, String orderId) {
    InboundEvent e = ctx.event();
    HandoverOutcome h =
        handovers.openOrNote(e.tenant(), e.fromE164(), reason, e.eventId(), e.text(), now(), policyLabel(ctx));
    ReplyKind kind = h.opened() ? ReplyKind.HANDOVER_OPENED : ReplyKind.HANDOVER_ALREADY_OPEN;
    return new ActionDecision(new ActionResult(type, orderId, ActionOutcome.HANDED_OVER, null), kind,
        List.of(new Fact("handover", Map.of("reason", reason.name()), List.of())), reason, EventStatus.PROCESSED);
  }

  private static ActionDecision done(ActionType type, String orderId, ReplyKind kind, List<Fact> facts) {
    return new ActionDecision(new ActionResult(type, orderId, ActionOutcome.DONE, null), kind, facts, null,
        EventStatus.PROCESSED);
  }

  private static Fact statusFact(String key, Order order) {
    return new Fact(key, Map.of("status", order.status().name()), List.of());
  }

  private static ActionType type(Intent intent) {
    return switch (intent) {
      case ORDER_LOOKUP -> ActionType.LOOKUP;
      case CANCEL -> ActionType.CANCEL;
      case ADDRESS_CHANGE -> ActionType.ADDRESS_CHANGE;
      case REFUND_REQUEST -> ActionType.REFUND_REQUEST;
      case HANDOVER -> ActionType.HANDOVER;
      default -> ActionType.NONE;
    };
  }

  private static PolicyRules rules(IntakeContext ctx) {
    return ctx.scope().policy() == null ? null : ctx.scope().policy().rules();
  }

  private static String policyLabel(IntakeContext ctx) {
    return ctx.scope().policy() == null ? null : ctx.scope().policy().label();
  }

  private Instant now() {
    return clock.instant();
  }

  private void auditAction(IntakeContext ctx, ActionType type, Order order, ActionOutcome result, String rule,
      boolean raced) {
    Map<String, Object> inputs = new LinkedHashMap<>();
    inputs.put("eventIds", List.of(ctx.event().eventId()));
    inputs.put("orderIds", List.of(order.orderId()));
    inputs.put("intent", ctx.understanding().value().intent().name());
    inputs.put("decidedBy", ctx.understanding().decidedBy());
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("result", result.name());
    output.put("statusBefore", order.status().name());
    output.put("rule", rule);
    output.put("raced", raced);
    audit.record(new AuditDraft(order.tenant(), ActorType.RULE, "rule:" + type.name().toLowerCase(),
        "action." + type.name().toLowerCase(), SubjectType.ORDER, order.orderId(), inputs, output,
        policyLabel(ctx), null, null, null));
  }

  private void auditChange(IntakeContext ctx, String action, String orderId, String from, String to) {
    Map<String, Object> inputs = new LinkedHashMap<>();
    inputs.put("eventIds", List.of(ctx.event().eventId()));
    inputs.put("orderIds", List.of(orderId));
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("from", from);
    output.put("to", to);
    audit.record(new AuditDraft(ctx.scope().tenant(), ActorType.RULE, "rule:" + action, action, SubjectType.ORDER,
        orderId, inputs, output, policyLabel(ctx), null, null, null));
  }
}
