package com.orderdesk.agent;

import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.orders.Order;
import com.orderdesk.scope.CustomerScope;
import com.orderdesk.scope.OrderIdRedactor;
import java.util.List;
import java.util.Optional;

/**
 * The F09 code rules, applied to every understanding from the model or the fallback (U4-I2,
 * U4-I4, F07). Code overrides the model: Bangla script means {@code BN}; injection can be raised
 * but never lowered; an order id is used only when it is in the customer's scope.
 */
public class UnderstandingRules {

  private final double confidenceThreshold;

  public UnderstandingRules(double confidenceThreshold) {
    this.confidenceThreshold = confidenceThreshold;
  }

  public Understanding apply(
      MessageUnderstanding raw, String decidedBy, String text, CustomerScope scope) {
    ReplyLanguage language = language(raw.language(), text);

    // Injection: the model's flag OR the detector. Never lowered. No intent, no order follows.
    boolean injection = raw.injectionSuspected() || InjectionDetector.suspicious(text);
    Intent intent = injection ? Intent.OTHER : raw.intent() == null ? Intent.OTHER : raw.intent();

    boolean otherPerson = PhoneFinder.hasOtherThan(text, scope.phoneE164());

    String orderId = null;
    boolean orderNotFound = false;
    boolean needsChoice = false;
    if (!injection) {
      String asked = raw.orderId();
      if (asked == null || asked.isBlank()) {
        List<String> inText = OrderIdRedactor.findIds(text);
        asked = inText.isEmpty() ? null : inText.get(0);
      }
      if (asked != null) {
        Optional<Order> own = scope.findOrder(normalise(asked));
        if (own.isPresent()) {
          orderId = own.get().orderId();
        } else {
          orderNotFound = true; // same answer as a missing id (F07)
        }
      } else if (intent.aboutAnOrder() && !otherPerson) {
        if (scope.orders().size() == 1) {
          orderId = scope.orders().get(0).orderId();
        } else if (scope.orders().size() > 1) {
          needsChoice = true;
        }
      }
    }

    MessageUnderstanding checked =
        new MessageUnderstanding(
            language,
            intent,
            orderId,
            injection ? null : raw.newAddress(),
            injection ? null : raw.reason(),
            raw.confidence(),
            injection);
    return new Understanding(
        checked,
        decidedBy,
        orderNotFound,
        otherPerson,
        raw.confidence() < confidenceThreshold,
        needsChoice);
  }

  private static ReplyLanguage language(ReplyLanguage claimed, String text) {
    if (LanguageDetector.bengaliShare(text) >= LanguageDetector.BN_SHARE) {
      return ReplyLanguage.BN;
    }
    if (claimed == null) {
      return LanguageDetector.detect(text);
    }
    // BN needs Bangla script; Bangla in Latin letters is Banglish.
    return claimed == ReplyLanguage.BN ? ReplyLanguage.BANGLISH : claimed;
  }

  /** {@code ord-2001}, {@code ORD 2001} → {@code ORD-2001}; anything else unchanged. */
  private static String normalise(String id) {
    List<String> found = OrderIdRedactor.findIds(id);
    return found.isEmpty() ? id.strip() : found.get(0);
  }
}
