package com.orderdesk.scope;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes order ids that are not the customer's from a text (the F07 reply filter, used by F10).
 */
public final class OrderIdRedactor {

  public static final String REPLACEMENT = "[order]";

  /**
   * {@code ORD}, an optional separator, digits. With a dash (any Unicode dash) the id is found
   * wherever it stands, even inside a word ({@code refORD-3001}, {@code ORD-3001_A}). Without one
   * ({@code ORD 3001}, {@code ORD3001}) it must not follow a letter, so words such as {@code record
   * 5} are left alone. The digits end at the first non-digit, whatever follows.
   */
  private static final Pattern ORDER_ID =
      Pattern.compile(
          "(?i)(?:ORD\\s*[-\\u2010-\\u2015\\u2212]\\s*|(?<![\\p{L}])ORD\\s*)(\\d+)(?!\\d)");

  private OrderIdRedactor() {}

  /** Every order id in the text, normalised to {@code ORD-<digits>}, in order of appearance. */
  public static java.util.List<String> findIds(String text) {
    java.util.List<String> ids = new java.util.ArrayList<>();
    if (text == null) {
      return ids;
    }
    Matcher m = ORDER_ID.matcher(text);
    while (m.find()) {
      ids.add("ORD-" + m.group(1));
    }
    return ids;
  }

  /** Replaces every order id that is not one of the customer's own with {@value #REPLACEMENT}. */
  public static String redact(String text, CustomerScope scope) {
    if (text == null) {
      return null;
    }
    Matcher m = ORDER_ID.matcher(text);
    StringBuilder out = new StringBuilder();
    while (m.find()) {
      boolean own = scope.findOrder("ORD-" + m.group(1)).isPresent();
      m.appendReplacement(out, Matcher.quoteReplacement(own ? m.group() : REPLACEMENT));
    }
    m.appendTail(out);
    return out.toString();
  }
}
