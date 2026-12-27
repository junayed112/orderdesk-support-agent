package com.orderdesk.refunds;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F15 rule 4 (U6 Q5): finds money amounts in the customer's words. Only a number next to a money
 * word counts (taka, tk, BDT, ৳, টাকা), so order ids, phone numbers and day counts never do.
 */
public final class PartialAmount {

  private static final String NUMBER = "([\\d০-৯][\\d০-৯,]*)";
  // Code review U8 #3: no letter on either side, rather than \b, so "500tk", "tk500" and "BDT500"
  // count (a digit next to a letter is not a word boundary) while "taka" inside a word does not.
  private static final String WORD = "(?<!\\p{L})(?:BDT|tk\\.?|taka)(?!\\p{L})|৳|টাকা";
  private static final String MONEY = "(?:" + WORD + ")";
  private static final Pattern BEFORE = Pattern.compile("(?iu)" + MONEY + "\\s*" + NUMBER);
  private static final Pattern AFTER = Pattern.compile("(?iu)" + NUMBER + "\\s*" + MONEY);
  private static final int MAX_DIGITS = 9;

  private PartialAmount() {}

  /** True when the text asks for an amount of money that is not the order total. */
  public static boolean asked(String text, long totalBdt) {
    if (text == null || text.isBlank()) {
      return false;
    }
    return other(BEFORE.matcher(text), totalBdt) || other(AFTER.matcher(text), totalBdt);
  }

  private static boolean other(Matcher m, long totalBdt) {
    while (m.find()) {
      long amount = toLong(m.group(1));
      if (amount != totalBdt) {
        return true;
      }
    }
    return false;
  }

  /** ASCII or Bangla digits with thousands commas; an absurd number is never the total. */
  static long toLong(String raw) {
    StringBuilder digits = new StringBuilder();
    for (char c : raw.toCharArray()) {
      if (c >= '০' && c <= '৯') {
        digits.append((char) ('0' + (c - '০')));
      } else if (Character.isDigit(c)) {
        digits.append(c);
      }
    }
    if (digits.isEmpty() || digits.length() > MAX_DIGITS) {
      return -1;
    }
    return Long.parseLong(digits.toString());
  }
}
