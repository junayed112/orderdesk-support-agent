package com.orderdesk.llm;

import com.orderdesk.agent.InjectionDetector;
import com.orderdesk.agent.Intent;
import com.orderdesk.agent.LanguageDetector;
import com.orderdesk.agent.MessageUnderstanding;
import com.orderdesk.agent.Reason;
import com.orderdesk.scope.OrderIdRedactor;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F08 last resort for F09: understanding by keywords in Bangla, Banglish and English, used when no
 * provider gives a usable answer. Its output goes through the same code rules as the model's.
 * Confidence is 0.7 when a keyword matched and 0.4 when nothing did (below the 0.6 threshold, so a
 * person follows up).
 */
public class RuleBasedFallback {

  static final double MATCHED = 0.7;
  static final double UNCLEAR = 0.4;

  /** Checked in this order: the first intent with a match wins. */
  private static final List<Map.Entry<Intent, Pattern>> RULES =
      List.of(
          Map.entry(
              Intent.HANDOVER,
              p("\\b(human|real person|agent|representative|manager|someone real)\\b|\\bmanush\\b|"
                  + "মানুষ|প্রতিনিধি")),
          Map.entry(
              Intent.POLICY_QUESTION,
              p("\\bwarrant(y|ies)\\b|\\bpolicy\\b|\\bhow (many|long)\\b|\\bkoto din\\b|\\bkoydin\\b|"
                  + "\\bcan i return\\b|\\breturn window\\b|ওয়ারেন্টি|কত দিন|কতদিন|নীতি")),
          Map.entry(
              Intent.ADDRESS_CHANGE,
              p("\\baddress\\b|\\bthikana\\b|ঠিকানা")),
          Map.entry(
              Intent.CANCEL,
              p("\\bcancel\\w*\\b|\\bbatil\\b|বাতিল")),
          Map.entry(
              Intent.REFUND_REQUEST,
              p("\\brefund\\w*\\b|\\bmoney back\\b|\\breturn\\b|\\bferot\\b|ফেরত|রিফান্ড")),
          Map.entry(
              Intent.ORDER_LOOKUP,
              p("\\bstatus\\b|\\bwhere\\b|\\btrack\\w*\\b|\\bordered\\b|\\bkobe\\b|\\bkothay\\b|"
                  + "\\bkoi\\b|\\bdeliver\\w*\\b|কবে|কোথায়|আসবে|স্ট্যাটাস")));

  private static final Pattern DAMAGED =
      p("\\b(damaged?|broken|torn|cracked|defective|expired)\\b|\\bchhera\\b|\\bchera\\b|\\bbhanga\\b|"
          + "\\bnosto\\b|ছেঁড়া|ছেড়া|ভাঙা|নষ্ট");
  private static final Pattern WRONG_ITEM = p("\\bwrong (item|product|size|colou?r)\\b|\\bbhul\\b|ভুল");
  private static final Pattern LATE = p("\\blate\\b|\\bdelay\\w*\\b|\\bderi\\b|দেরি");
  private static final Pattern ADDRESS =
      p("\\baddress\\s+(?:to|is|:)\\s*(.+)$|\\bthikana\\s*(?:holo|:)?\\s*(.+)$|ঠিকানা\\s*[:ঃ]?\\s*(.+)$");

  public MessageUnderstanding understand(String text) {
    String t = text == null ? "" : text;
    boolean injection = InjectionDetector.suspicious(t);
    Intent intent = Intent.OTHER;
    boolean matched = false;
    if (!injection) {
      for (Map.Entry<Intent, Pattern> rule : RULES) {
        if (rule.getValue().matcher(t).find()) {
          intent = rule.getKey();
          matched = true;
          break;
        }
      }
    }
    List<String> ids = OrderIdRedactor.findIds(t);
    String orderId = injection || ids.isEmpty() ? null : ids.get(0);
    return new MessageUnderstanding(
        LanguageDetector.detect(t),
        intent,
        orderId,
        intent == Intent.ADDRESS_CHANGE ? newAddress(t) : null,
        intent == Intent.REFUND_REQUEST ? reason(t) : null,
        matched || injection ? MATCHED : UNCLEAR,
        injection);
  }

  private static Reason reason(String text) {
    if (DAMAGED.matcher(text).find()) {
      return Reason.DAMAGED;
    }
    if (WRONG_ITEM.matcher(text).find()) {
      return Reason.WRONG_ITEM;
    }
    if (LATE.matcher(text).find()) {
      return Reason.LATE_DELIVERY;
    }
    return null;
  }

  private static String newAddress(String text) {
    Matcher m = ADDRESS.matcher(text.strip());
    if (!m.find()) {
      return null;
    }
    for (int g = 1; g <= m.groupCount(); g++) {
      if (m.group(g) != null && !m.group(g).isBlank()) {
        String address = m.group(g).strip();
        return address.length() > 300 ? address.substring(0, 300) : address;
      }
    }
    return null;
  }

  private static Pattern p(String regex) {
    return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
  }
}
