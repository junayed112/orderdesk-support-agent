package com.orderdesk.agent;

import com.orderdesk.inbox.EventHandler;
import com.orderdesk.inbox.EventStatus;
import com.orderdesk.inbox.HandlerResult;
import com.orderdesk.inbox.IntakeContext;
import com.orderdesk.scope.CustomerScope;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * The U4 decision step (code only, inside the conversation turn): from the understanding, the
 * arrival and the scope to the reply kind and its facts. U4 runs no actions (plan Q4).
 */
@Component
public class AgentHandler implements EventHandler {

  public AgentHandler() {}

  @Override
  public HandlerResult handle(IntakeContext context) {
    Understanding u = context.understanding();
    MessageUnderstanding m = u.value();
    CustomerScope scope = context.scope();
    ReplyKind kind = kind(context, u);

    List<Fact> facts = List.of();
    if (kind == ReplyKind.POLICY_ANSWER) {
      facts = PolicyFacts.relevantTo(context.event().text(), PolicyFacts.of(scope.policy(), scope.orders()));
    } else if (kind == ReplyKind.NEEDS_INFO) {
      String ids = scope.orders().stream().map(o -> o.orderId()).collect(Collectors.joining(", "));
      facts = List.of(new Fact("orderChoice", Map.of("orderIds", ids), List.of()));
    }
    boolean refusal = kind.refusal();
    ReplyFacts replyFacts =
        new ReplyFacts(
            kind,
            m.language(),
            refusal ? null : m.orderId(),
            facts,
            PolicyFacts.mayStateWarrantyDuration(scope.policy() == null ? null : scope.policy().rules()),
            scope.policy() == null ? null : scope.policy().label());
    return new HandlerResult(replyFacts, List.of(), u.decidedBy(), EventStatus.PROCESSED);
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
    if (!context.mayChangeState() && m.intent().changesState()) {
      return ReplyKind.SUPERSEDED_NOTED;
    }
    if (u.needsOrderChoice()) {
      return ReplyKind.NEEDS_INFO;
    }
    if (m.intent().aboutAnOrder() && context.scope().orders().isEmpty()) {
      return ReplyKind.NO_ORDERS_ON_NUMBER;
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
