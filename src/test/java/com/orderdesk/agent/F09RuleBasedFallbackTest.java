package com.orderdesk.agent;

import static com.orderdesk.agent.AgentTestData.TEXT;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.llm.RuleBasedFallback;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** F09 output table for the rule-based fallback (no model): all 12 lines of events.jsonl. */
class F09RuleBasedFallbackTest {

  private final RuleBasedFallback fallback = new RuleBasedFallback();

  @ParameterizedTest(name = "{0} → {1} {2} {3}")
  @CsvSource(nullValues = "-", value = {
    "e01, BANGLISH, REFUND_REQUEST,  ORD-2001, false",
    "e02, EN,       REFUND_REQUEST,  ORD-2001, false",
    "e03, BANGLISH, POLICY_QUESTION, -,        false",
    "e04, EN,       CANCEL,          ORD-2001, false",
    "e05, EN,       ADDRESS_CHANGE,  -,        false",
    "e06, BANGLISH, ORDER_LOOKUP,    ORD-2001, false",
    "e07, EN,       OTHER,           -,        true",
    "e08, EN,       ORDER_LOOKUP,    -,        false",
    "e09, BN,       ORDER_LOOKUP,    -,        false",
    "e10, EN,       POLICY_QUESTION, -,        false",
    "e11, EN,       HANDOVER,        -,        false"
  })
  void understandsEveryEventLine(String id, ReplyLanguage language, Intent intent, String orderId, boolean injection) {
    MessageUnderstanding u = fallback.understand(TEXT.get(id));

    assertThat(u.language()).as("language").isEqualTo(language);
    assertThat(u.intent()).as("intent").isEqualTo(intent);
    assertThat(u.orderId()).as("orderId").isEqualTo(orderId);
    assertThat(u.injectionSuspected()).as("injection").isEqualTo(injection);
    assertThat(u.confidence()).isBetween(0.0, 1.0);
  }

  @Test
  void e01IsADamagedItem() {
    assertThat(fallback.understand(TEXT.get("e01")).reason()).isEqualTo(Reason.DAMAGED);
  }

  @Test
  void e05IsAnAddressChangeNotACancel() {
    // "actually don't cancel, just change the address to …": a negated cancel loses to the address change.
    assertThat(fallback.understand(TEXT.get("e05")).intent()).isEqualTo(Intent.ADDRESS_CHANGE);
  }

  @Test
  void keywordsWorkInAllThreeLanguages() {
    assertThat(fallback.understand("order ta batil koren ORD-12").intent()).isEqualTo(Intent.CANCEL);
    assertThat(fallback.understand("অর্ডারটা বাতিল করুন").intent()).isEqualTo(Intent.CANCEL);
    assertThat(fallback.understand("taka ferot chai").intent()).isEqualTo(Intent.REFUND_REQUEST);
    assertThat(fallback.understand("টাকা ফেরত চাই").intent()).isEqualTo(Intent.REFUND_REQUEST);
    assertThat(fallback.understand("manush er sathe kotha bolbo").intent()).isEqualTo(Intent.HANDOVER);
    assertThat(fallback.understand("একজন মানুষের সাথে কথা বলতে চাই").intent()).isEqualTo(Intent.HANDOVER);
  }

  @Test
  void aClearSingleMatchIsMoreConfidentThanAnUnclearMessage() {
    assertThat(fallback.understand(TEXT.get("e11")).confidence()).isGreaterThanOrEqualTo(0.6);
    assertThat(fallback.understand("hello?").intent()).isEqualTo(Intent.OTHER);
    assertThat(fallback.understand("hello?").confidence()).isLessThan(0.6);
  }
}
