package com.orderdesk.agent;

import com.orderdesk.orders.PhoneNormalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bangladesh mobile numbers written in free text ({@code 01711000001}, {@code 01711-000001},
 * {@code +880 1711-000001}), normalised to E.164 by {@link PhoneNormalizer}.
 */
final class PhoneFinder {

  private static final Pattern PHONE =
      Pattern.compile("(?<![\\d+])(?:\\+?\\s?88[\\s-]?)?0?[\\s-]?1[3-9](?:[\\s-]?\\d){8}(?!\\d)");

  private PhoneFinder() {}

  static List<String> find(String text) {
    List<String> phones = new ArrayList<>();
    if (text == null) {
      return phones;
    }
    Matcher m = PHONE.matcher(text);
    while (m.find()) {
      String digits = m.group().replaceAll("[^\\d]", "");
      String local = digits.startsWith("880") ? digits.substring(3) : digits.startsWith("88") ? digits.substring(2) : digits;
      if (!local.startsWith("0")) {
        local = "0" + local;
      }
      PhoneNormalizer.normalize(local).ifPresent(phones::add);
    }
    return phones;
  }

  /** True when the text holds a phone number other than {@code ownE164}. */
  static boolean hasOtherThan(String text, String ownE164) {
    return find(text).stream().anyMatch(p -> !p.equals(ownE164));
  }
}
