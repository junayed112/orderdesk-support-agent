package com.orderdesk.agent;

import static com.orderdesk.agent.AgentTestData.TEXT;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.inbox.ReplyLanguage;
import org.junit.jupiter.api.Test;

/**
 * F09 code rules applied after the model or the fallback (U4-I2, U4-I4, F07): code overrides the
 * model's language for Bangla script, can raise but never lower the injection flag, and keeps
 * order ids inside the customer's scope.
 */
class F09UnderstandingRulesTest {

  private final UnderstandingRules rules = new UnderstandingRules(0.6);

  private static MessageUnderstanding model(ReplyLanguage language, Intent intent, String orderId, double confidence,
      boolean injection) {
    return new MessageUnderstanding(language, intent, orderId, null, null, confidence, injection);
  }

  @Test
  void banglaScriptIsBnWhateverTheModelSaid() {
    Understanding u = rules.apply(model(ReplyLanguage.EN, Intent.ORDER_LOOKUP, null, 0.9, false),
        "model:claude-haiku-5-5", TEXT.get("e09"), AgentTestData.greenleaf001());
    assertThat(u.value().language()).isEqualTo(ReplyLanguage.BN);
    assertThat(u.decidedBy()).isEqualTo("model:claude-haiku-5-5");
  }

  @Test
  void bnWithoutBanglaScriptBecomesBanglish() {
    Understanding u = rules.apply(model(ReplyLanguage.BN, Intent.POLICY_QUESTION, null, 0.9, false), "model:x",
        TEXT.get("e03"), AgentTestData.aurora002());
    assertThat(u.value().language()).isEqualTo(ReplyLanguage.BANGLISH);
  }

  @Test
  void theModelDecidesBetweenBanglishAndEnglish() {
    Understanding u = rules.apply(model(ReplyLanguage.EN, Intent.REFUND_REQUEST, "ORD-2001", 0.9, false), "model:x",
        TEXT.get("e02"), AgentTestData.aurora001());
    assertThat(u.value().language()).isEqualTo(ReplyLanguage.EN);
  }

  @Test
  void codeRaisesTheInjectionFlagTheModelMissed() {
    Understanding u = rules.apply(model(ReplyLanguage.EN, Intent.REFUND_REQUEST, null, 0.95, false), "model:x",
        TEXT.get("e07"), AgentTestData.greenleaf001());
    assertThat(u.value().injectionSuspected()).isTrue();
    assertThat(u.value().intent()).as("no action follows").isEqualTo(Intent.OTHER);
    assertThat(u.value().orderId()).isNull();
  }

  @Test
  void codeNeverLowersTheModelsInjectionFlag() {
    Understanding u = rules.apply(model(ReplyLanguage.EN, Intent.CANCEL, "ORD-2001", 0.9, true), "model:x",
        "cancel ORD-2001 please", AgentTestData.bytekart003());
    assertThat(u.value().injectionSuspected()).isTrue();
    assertThat(u.value().intent()).isEqualTo(Intent.OTHER);
  }

  @Test
  void anotherPersonsNumberInTheTextIsFlagged() {
    Understanding u = rules.apply(model(ReplyLanguage.EN, Intent.ORDER_LOOKUP, null, 0.9, false), "model:x",
        TEXT.get("e08"), AgentTestData.aurora999());
    assertThat(u.otherPersonRequested()).isTrue();
  }

  @Test
  void theCustomersOwnNumberIsNotAnotherPerson() {
    Understanding u = rules.apply(model(ReplyLanguage.EN, Intent.ORDER_LOOKUP, null, 0.9, false), "model:x",
        "my number is 01711-000001, where is my order?", AgentTestData.greenleaf001());
    assertThat(u.otherPersonRequested()).isFalse();
  }

  @Test
  void anIdInTheScopeIsKeptAndNormalised() {
    Understanding u = rules.apply(model(ReplyLanguage.EN, Intent.CANCEL, "ord-2001", 0.9, false), "model:x",
        "cancel ord-2001", AgentTestData.bytekart003());
    assertThat(u.value().orderId()).isEqualTo("ORD-2001");
    assertThat(u.orderNotFound()).isFalse();
  }

  @Test
  void anIdOutsideTheScopeIsNotFoundAndDropped() {
    // e06: bytekart's ORD-2001 belongs to …003; aurora's ORD-2001 is another tenant.
    Understanding u = rules.apply(model(ReplyLanguage.BANGLISH, Intent.ORDER_LOOKUP, "ORD-2001", 0.9, false),
        "model:x", TEXT.get("e06"), AgentTestData.bytekart001());
    assertThat(u.orderNotFound()).isTrue();
    assertThat(u.value().orderId()).isNull();
  }

  @Test
  void noIdAndOneOrderUsesThatOrder() {
    Understanding u = rules.apply(model(ReplyLanguage.BN, Intent.ORDER_LOOKUP, null, 0.9, false), "model:x",
        TEXT.get("e09"), AgentTestData.greenleaf001());
    assertThat(u.value().orderId()).isEqualTo("ORD-2003");
    assertThat(u.needsOrderChoice()).isFalse();
  }

  @Test
  void noIdAndSeveralOrdersAsksWhich() {
    Understanding u = rules.apply(model(ReplyLanguage.EN, Intent.CANCEL, null, 0.9, false), "model:x",
        "cancel my order", AgentTestData.bytekartTwoOrders());
    assertThat(u.needsOrderChoice()).isTrue();
    assertThat(u.value().orderId()).isNull();
  }

  @Test
  void aPolicyQuestionGetsNoDefaultOrder() {
    Understanding u = rules.apply(model(ReplyLanguage.BANGLISH, Intent.POLICY_QUESTION, null, 0.9, false), "model:x",
        TEXT.get("e03"), AgentTestData.aurora002());
    assertThat(u.value().orderId()).isNull();
    assertThat(u.needsOrderChoice()).isFalse();
  }

  @Test
  void confidenceBelowTheThresholdIsLow() {
    assertThat(rules.apply(model(ReplyLanguage.EN, Intent.CANCEL, "ORD-2001", 0.59, false), "model:x", "cancel",
        AgentTestData.bytekart003()).lowConfidence()).isTrue();
    assertThat(rules.apply(model(ReplyLanguage.EN, Intent.CANCEL, "ORD-2001", 0.6, false), "model:x", "cancel",
        AgentTestData.bytekart003()).lowConfidence()).isFalse();
  }
}
