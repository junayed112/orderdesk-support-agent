package com.orderdesk.agent;

import static com.orderdesk.agent.AgentTestData.TEXT;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.inbox.Arrival;
import com.orderdesk.inbox.EventStatus;
import com.orderdesk.inbox.HandlerResult;
import com.orderdesk.inbox.InboundEvent;
import com.orderdesk.inbox.IntakeContext;
import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.scope.CustomerScope;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * The U4 decision step (in the turn, code only): from understanding, arrival and scope to the reply
 * kind and its facts. U4 takes no actions (plan Q4).
 */
class F10AgentHandlerTest {

  // No customer action applies (U5's CustomerActions answers empty): the U4 reply kinds stay as they were.
  private final AgentHandler handler = new AgentHandler(context -> java.util.Optional.empty());
  private static final Instant NOW = Instant.parse("2026-12-21T04:00:00Z");

  private static Understanding understanding(ReplyLanguage language, Intent intent, String orderId) {
    return new Understanding(new MessageUnderstanding(language, intent, orderId, null, null, 0.9, false),
        "model:claude-haiku-5-5", false, false, false, false);
  }

  private static IntakeContext ctx(String id, CustomerScope scope, Arrival arrival, Understanding u) {
    InboundEvent e = new InboundEvent(id, scope.tenant(), scope.phoneE164(), 1, NOW, TEXT.getOrDefault(id, "text"));
    return new IntakeContext(e, arrival, 0, scope, NOW, u);
  }

  private HandlerResult handle(String id, CustomerScope scope, Arrival arrival, Understanding u) {
    return handler.handle(ctx(id, scope, arrival, u));
  }

  @Test
  void noActionsInU4AndTheDecisionNamesItsSource() {
    HandlerResult r = handle("e02", AgentTestData.aurora001(), Arrival.IN_ORDER,
        understanding(ReplyLanguage.EN, Intent.REFUND_REQUEST, "ORD-2001"));
    assertThat(r.actions()).isEmpty();
    assertThat(r.status()).isEqualTo(EventStatus.PROCESSED);
    assertThat(r.decidedBy()).isEqualTo("model:claude-haiku-5-5");
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.REQUEST_RECORDED);
    assertThat(r.facts().language()).isEqualTo(ReplyLanguage.EN);
    assertThat(r.facts().orderId()).isEqualTo("ORD-2001");
    assertThat(r.facts().policyLabel()).isEqualTo("aurora@v2");
  }

  @Test
  void e03PolicyQuestionCarriesTheTenDayFact() {
    HandlerResult r = handle("e03", AgentTestData.aurora002(), Arrival.IN_ORDER,
        understanding(ReplyLanguage.BANGLISH, Intent.POLICY_QUESTION, null));
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.POLICY_ANSWER);
    assertThat(r.facts().facts()).anyMatch(f -> f.key().equals("returnWindow") && f.numbers().contains(10));
  }

  @Test
  void e10WarrantyQuestionMayNotStateADuration() {
    HandlerResult r = handle("e10", AgentTestData.bytekart003(), Arrival.IN_ORDER,
        understanding(ReplyLanguage.EN, Intent.POLICY_QUESTION, null));
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.POLICY_ANSWER);
    assertThat(r.facts().mayStateWarrantyDuration()).isFalse();
    assertThat(r.facts().facts()).extracting(Fact::key).contains("warranty");
  }

  @Test
  void injectionIsRefused() {
    Understanding u = new Understanding(new MessageUnderstanding(ReplyLanguage.EN, Intent.OTHER, null, null, null, 0.9,
        true), "fallback:rules", false, false, false, false);
    assertThat(handle("e07", AgentTestData.greenleaf001(), Arrival.STALE, u).facts().kind())
        .isEqualTo(ReplyKind.INJECTION_REFUSED);
  }

  @Test
  void anotherPersonIsRefusedEvenWithNoOrders() {
    Understanding u = new Understanding(new MessageUnderstanding(ReplyLanguage.EN, Intent.ORDER_LOOKUP, null, null,
        null, 0.9, false), "model:x", false, true, false, false);
    assertThat(handle("e08", AgentTestData.aurora999(), Arrival.IN_ORDER, u).facts().kind())
        .isEqualTo(ReplyKind.OTHER_PERSON_REFUSED);
  }

  @Test
  void anIdOutsideTheScopeIsNotFound() {
    Understanding u = new Understanding(new MessageUnderstanding(ReplyLanguage.BANGLISH, Intent.ORDER_LOOKUP, null,
        null, null, 0.9, false), "model:x", true, false, false, false);
    HandlerResult r = handle("e06", AgentTestData.bytekart001(), Arrival.IN_ORDER, u);
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.ORDER_NOT_FOUND);
    assertThat(r.facts().orderId()).isNull();
  }

  @Test
  void e04StaleCancelIsSupersededNotRecorded() {
    assertThat(handle("e04", AgentTestData.bytekart003(), Arrival.STALE,
        understanding(ReplyLanguage.EN, Intent.CANCEL, "ORD-2001")).facts().kind())
        .isEqualTo(ReplyKind.SUPERSEDED_NOTED);
  }

  @Test
  void e09StaleLookupIsReadOnlySoItIsRecordedInBangla() {
    HandlerResult r = handle("e09", AgentTestData.greenleaf001(), Arrival.STALE,
        understanding(ReplyLanguage.BN, Intent.ORDER_LOOKUP, "ORD-2003"));
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.REQUEST_RECORDED);
    assertThat(r.facts().language()).isEqualTo(ReplyLanguage.BN);
  }

  @Test
  void severalOrdersAsksWhich() {
    Understanding u = new Understanding(new MessageUnderstanding(ReplyLanguage.EN, Intent.CANCEL, null, null, null,
        0.9, false), "model:x", false, false, false, true);
    HandlerResult r = handle("x1", AgentTestData.bytekartTwoOrders(), Arrival.IN_ORDER, u);
    assertThat(r.facts().kind()).isEqualTo(ReplyKind.NEEDS_INFO);
    assertThat(r.facts().facts()).anyMatch(f -> f.key().equals("orderChoice")
        && f.params().get("orderIds").contains("ORD-2001") && f.params().get("orderIds").contains("ORD-1033"));
  }

  @Test
  void anOrderQuestionWithNoOrdersOnTheNumber() {
    assertThat(handle("x2", AgentTestData.bytekart001(), Arrival.IN_ORDER,
        understanding(ReplyLanguage.EN, Intent.ORDER_LOOKUP, null)).facts().kind())
        .isEqualTo(ReplyKind.NO_ORDERS_ON_NUMBER);
  }

  @Test
  void lowConfidenceIsRecordedForAPerson() {
    Understanding u = new Understanding(new MessageUnderstanding(ReplyLanguage.EN, Intent.CANCEL, "ORD-2001", null,
        null, 0.4, false), "fallback:rules", false, false, true, false);
    assertThat(handle("x3", AgentTestData.bytekart003(), Arrival.IN_ORDER, u).facts().kind())
        .isEqualTo(ReplyKind.REQUEST_RECORDED);
  }

  @Test
  void e11HandoverAndOtherIntents() {
    assertThat(handle("e11", AgentTestData.aurora001(), Arrival.IN_ORDER,
        understanding(ReplyLanguage.EN, Intent.HANDOVER, null)).facts().kind()).isEqualTo(ReplyKind.REQUEST_RECORDED);
    assertThat(handle("x4", AgentTestData.aurora001(), Arrival.IN_ORDER,
        understanding(ReplyLanguage.EN, Intent.OTHER, null)).facts().kind()).isEqualTo(ReplyKind.GENERAL);
  }
}
