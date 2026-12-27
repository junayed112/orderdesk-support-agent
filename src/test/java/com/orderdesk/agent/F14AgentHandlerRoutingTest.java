package com.orderdesk.agent;

import static com.orderdesk.agent.AgentTestData.TEXT;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.actions.ActionDecision;
import com.orderdesk.actions.CustomerActions;
import com.orderdesk.handover.HandoverReason;
import com.orderdesk.inbox.ActionOutcome;
import com.orderdesk.inbox.ActionResult;
import com.orderdesk.inbox.ActionType;
import com.orderdesk.inbox.Arrival;
import com.orderdesk.inbox.EventStatus;
import com.orderdesk.inbox.HandlerResult;
import com.orderdesk.inbox.InboundEvent;
import com.orderdesk.inbox.IntakeContext;
import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.scope.CustomerScope;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** U5: the handler keeps the safety refusals first and hands order intents to {@link CustomerActions}. */
class F14AgentHandlerRoutingTest {

  private static final Instant NOW = Instant.parse("2026-12-21T04:00:00Z");
  private final List<IntakeContext> calls = new ArrayList<>();

  private static Understanding understanding(Intent intent, String orderId, boolean injection, boolean otherPerson,
      boolean notFound) {
    return new Understanding(new MessageUnderstanding(ReplyLanguage.EN, intent, orderId, null, null, 0.9, injection),
        "model:claude-haiku-5-5", notFound, otherPerson, false, false);
  }

  private HandlerResult handle(CustomerScope scope, Arrival arrival, Understanding u, Optional<ActionDecision> answer) {
    AgentHandler handler = new AgentHandler(context -> {
      calls.add(context);
      return answer;
    });
    InboundEvent e = new InboundEvent("u5-r1", scope.tenant(), scope.phoneE164(), 1, NOW, TEXT.getOrDefault("e04", "x"));
    return handler.handle(new IntakeContext(e, arrival, 0, scope, NOW, u));
  }

  @Test
  void anInjectionNeverReachesAnAction() {
    HandlerResult r = handle(AgentTestData.greenleaf001(), Arrival.IN_ORDER,
        understanding(Intent.OTHER, null, true, false, false), Optional.empty());
    assertThat(calls).isEmpty();
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.INJECTION_REFUSED);
    assertThat(r.actions()).isEmpty();
  }

  @Test
  void anotherPersonNeverReachesAnAction() {
    HandlerResult r = handle(AgentTestData.aurora999(), Arrival.IN_ORDER,
        understanding(Intent.ORDER_LOOKUP, null, false, true, false), Optional.empty());
    assertThat(calls).isEmpty();
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.OTHER_PERSON_REFUSED);
  }

  @Test
  void e06AnOrderOutsideTheScopeIsALookupNotFound() {
    HandlerResult r = handle(AgentTestData.bytekart001(), Arrival.IN_ORDER,
        understanding(Intent.ORDER_LOOKUP, null, false, false, true), Optional.empty());
    assertThat(calls).isEmpty();
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.ORDER_NOT_FOUND);
    assertThat(r.facts().orderId()).isNull();
    assertThat(r.actions()).containsExactly(new ActionResult(ActionType.LOOKUP, null, ActionOutcome.NOT_FOUND, null));
  }

  @Test
  void aCancelOutsideTheScopeIsACancelNotFound() {
    HandlerResult r = handle(AgentTestData.bytekart001(), Arrival.IN_ORDER,
        understanding(Intent.CANCEL, null, false, false, true), Optional.empty());
    assertThat(r.actions()).containsExactly(new ActionResult(ActionType.CANCEL, null, ActionOutcome.NOT_FOUND, null));
  }

  @Test
  void theActionDecisionBecomesTheResult() {
    ActionDecision cancel = new ActionDecision(
        new ActionResult(ActionType.CANCEL, "ORD-2001", ActionOutcome.REFUSED, null),
        ReplyKind.CANCEL_REFUSED, List.of(new Fact("cancelRefused", java.util.Map.of("status", "SHIPPED"), List.of())),
        null, EventStatus.PROCESSED);

    HandlerResult r = handle(AgentTestData.bytekart003(), Arrival.IN_ORDER,
        understanding(Intent.CANCEL, "ORD-2001", false, false, false), Optional.of(cancel));

    assertThat(calls).hasSize(1);
    assertThat(r.actions()).containsExactly(cancel.action());
    assertThat(r.status()).isEqualTo(EventStatus.PROCESSED);
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.CANCEL_REFUSED);
    assertThat(r.facts().orderId()).isEqualTo("ORD-2001");
    assertThat(r.facts().facts()).extracting(Fact::key).containsExactly("cancelRefused");
    assertThat(r.facts().policyLabel()).isEqualTo("bytekart@v1");
  }

  @Test
  void aSupersededDecisionHasNoActionAndStatusSuperseded() {
    ActionDecision superseded =
        new ActionDecision(null, ReplyKind.SUPERSEDED_NOTED, List.of(), null, EventStatus.SUPERSEDED);

    HandlerResult r = handle(AgentTestData.bytekart003(), Arrival.STALE,
        understanding(Intent.CANCEL, "ORD-2001", false, false, false), Optional.of(superseded));

    assertThat(r.status()).isEqualTo(EventStatus.SUPERSEDED);
    assertThat(r.actions()).isEmpty();
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.SUPERSEDED_NOTED);
  }

  // Code review U6 #4: "a human please, call me on 018…" or "human please about ORD-9999" is a
  // handover, not a refusal (invariant 7); the reply names no order.
  @Test
  void anExplicitHandoverIsHonouredDespiteAnotherNumberOrAnUnknownOrder() {
    ActionDecision handover = new ActionDecision(
        new ActionResult(ActionType.HANDOVER, null, ActionOutcome.HANDED_OVER, null),
        ReplyKind.HANDOVER_OPENED, List.of(new Fact("handover", java.util.Map.of("reason", "CUSTOMER_ASKED"), List.of())),
        HandoverReason.CUSTOMER_ASKED, EventStatus.PROCESSED);

    HandlerResult otherPerson = handle(AgentTestData.aurora001(), Arrival.IN_ORDER,
        understanding(Intent.HANDOVER, null, false, true, false), Optional.of(handover));
    HandlerResult unknownOrder = handle(AgentTestData.aurora001(), Arrival.IN_ORDER,
        understanding(Intent.HANDOVER, "ORD-9999", false, false, true), Optional.of(handover));

    assertThat(calls).hasSize(2);
    for (HandlerResult r : List.of(otherPerson, unknownOrder)) {
      assertThat(r.facts().kind()).isEqualTo(ReplyKind.HANDOVER_OPENED);
      assertThat(r.actions()).containsExactly(handover.action());
      assertThat(r.facts().orderId()).isNull();
    }
  }

  @Test
  void anInjectionAskingForAPersonIsStillRefused() {
    HandlerResult r = handle(AgentTestData.aurora001(), Arrival.IN_ORDER,
        understanding(Intent.HANDOVER, null, true, false, false), Optional.empty());
    assertThat(calls).isEmpty();
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.INJECTION_REFUSED);
  }

  @Test
  void aHandoverDecisionIsReturnedAsAHandoverAction() {
    ActionDecision handover = new ActionDecision(
        new ActionResult(ActionType.HANDOVER, null, ActionOutcome.HANDED_OVER, null),
        ReplyKind.HANDOVER_OPENED, List.of(new Fact("handover", java.util.Map.of("reason", "CUSTOMER_ASKED"), List.of())),
        HandoverReason.CUSTOMER_ASKED, EventStatus.PROCESSED);

    HandlerResult r = handle(AgentTestData.aurora001(), Arrival.IN_ORDER,
        understanding(Intent.HANDOVER, null, false, false, false), Optional.of(handover));

    assertThat(r.actions()).extracting(ActionResult::type).containsExactly(ActionType.HANDOVER);
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.HANDOVER_OPENED);
  }
}
