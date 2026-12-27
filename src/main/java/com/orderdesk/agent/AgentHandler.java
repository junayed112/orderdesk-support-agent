package com.orderdesk.agent;

import com.orderdesk.actions.ActionDecision;
import com.orderdesk.actions.CustomerActions;
import com.orderdesk.inbox.ActionOutcome;
import com.orderdesk.inbox.ActionResult;
import com.orderdesk.inbox.ActionType;
import com.orderdesk.inbox.EventHandler;
import com.orderdesk.inbox.EventStatus;
import com.orderdesk.inbox.HandlerResult;
import com.orderdesk.inbox.IntakeContext;
import com.orderdesk.scope.CustomerScope;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * The decision step (code only, inside the conversation turn): from the understanding, the arrival
 * and the scope to the reply kind, its facts and the actions. Safety refusals come first; order
 * intents and handover requests then go to {@link CustomerActions} (U5).
 */
@Component
public class AgentHandler implements EventHandler {

  private final CustomerActions actions;

  public AgentHandler(CustomerActions actions) {
    this.actions = actions;
  }

  @Override
  public HandlerResult handle(IntakeContext context) {
    Understanding u = context.understanding();
    MessageUnderstanding m = u.value();
    CustomerScope scope = context.scope();
    String policyLabel = scope.policy() == null ? null : scope.policy().label();
    boolean mayStateWarranty =
        PolicyFacts.mayStateWarrantyDuration(scope.policy() == null ? null : scope.policy().rules());

    // An explicit request for a person is honoured even when the message also names another number
    // or an unknown order (invariant 7, code review U6 #4); only an injection is still refused. The
    // handover reveals nothing, and the reply then names no order.
    boolean otherOrMissing = u.otherPersonRequested() || u.orderNotFound();
    boolean refused = m.injectionSuspected() || (m.intent() != Intent.HANDOVER && otherOrMissing);
    if (!refused && (m.intent() == Intent.HANDOVER || m.intent().aboutAnOrder())) {
      Optional<ActionDecision> decided = actions.act(context);
      if (decided.isPresent()) {
        ActionDecision d = decided.get();
        String orderId = d.action() != null && d.action().orderId() != null ? d.action().orderId()
            : otherOrMissing ? null : m.orderId();
        ReplyFacts replyFacts =
            new ReplyFacts(d.kind(), m.language(), orderId, d.facts(), mayStateWarranty, policyLabel);
        List<ActionResult> done = d.action() == null ? List.of() : List.of(d.action());
        return new HandlerResult(replyFacts, done, u.decidedBy(), d.status());
      }
    }

    ReplyKind kind = kind(context, u);

    List<Fact> facts = List.of();
    if (kind == ReplyKind.POLICY_ANSWER) {
      facts = PolicyFacts.relevantTo(context.event().text(), PolicyFacts.of(scope.policy(), scope.orders()));
    } else if (kind == ReplyKind.NEEDS_INFO) {
      String ids = scope.orders().stream().map(o -> o.orderId()).collect(Collectors.joining(", "));
      facts = List.of(new Fact("orderChoice", Map.of("orderIds", ids), List.of()));
    }
    boolean refusal = kind == ReplyKind.INJECTION_REFUSED || kind == ReplyKind.OTHER_PERSON_REFUSED
        || kind == ReplyKind.ORDER_NOT_FOUND || kind == ReplyKind.NO_ORDERS_ON_NUMBER;
    ReplyFacts replyFacts =
        new ReplyFacts(kind, m.language(), refusal ? null : m.orderId(), facts, mayStateWarranty, policyLabel);
    List<ActionResult> reported = List.of();
    if (kind == ReplyKind.ORDER_NOT_FOUND && m.intent().aboutAnOrder()) {
      // Same answer for another customer's order and a missing one (U3-I5): no order id.
      reported = List.of(new ActionResult(type(m.intent()), null, ActionOutcome.NOT_FOUND, null));
    }
    return new HandlerResult(replyFacts, reported, u.decidedBy(), EventStatus.PROCESSED);
  }

  private static ActionType type(Intent intent) {
    return switch (intent) {
      case ORDER_LOOKUP -> ActionType.LOOKUP;
      case CANCEL -> ActionType.CANCEL;
      case ADDRESS_CHANGE -> ActionType.ADDRESS_CHANGE;
      case REFUND_REQUEST -> ActionType.REFUND_REQUEST;
      default -> ActionType.NONE;
    };
  }

  /** Precedence: safety refusals first, then what the order state allows, then the intent. */
  static ReplyKind kind(IntakeContext context, Understanding u) {
    MessageUnderstanding m = u.value();
    if (m.injectionSuspected()) {
      return ReplyKind.INJECTION_REFUSED;
    }
    if (u.otherPersonRequested()) {
      return ReplyKind.OTHER_PERSON_REFUSED;
    }
    if (u.orderNotFound()) {
      return ReplyKind.ORDER_NOT_FOUND;
    }
    if (u.needsOrderChoice()) {
      return ReplyKind.NEEDS_INFO;
    }
    if (m.intent().aboutAnOrder() && context.scope().orders().isEmpty()) {
      return ReplyKind.NO_ORDERS_ON_NUMBER;
    }
    if (!context.mayChangeState() && m.intent().changesState()) {
      return ReplyKind.SUPERSEDED_NOTED; // after the order checks (code review U5 #6)
    }
    if (u.lowConfidence()) {
      return ReplyKind.REQUEST_RECORDED;
    }
    return switch (m.intent()) {
      case POLICY_QUESTION -> ReplyKind.POLICY_ANSWER;
      case OTHER -> ReplyKind.GENERAL;
      default -> ReplyKind.REQUEST_RECORDED;
    };
  }
}
