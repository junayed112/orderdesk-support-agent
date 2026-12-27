package com.orderdesk.actions;

import com.orderdesk.orders.Order;
import com.orderdesk.policies.PolicyRules;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * F13: may this order's address change, and did the new address really come from the customer?
 * Pure: no database, no model.
 */
public final class AddressChangePolicy {

  private AddressChangePolicy() {}

  public static ActionVerdict decide(Order order, PolicyRules rules, String newAddress, String messageText) {
    if (!order.actionable()) {
      return ActionVerdict.UNDECIDED_ORDER;
    }
    if (rules == null || rules.addressChangeAllowedStatuses() == null) {
      return ActionVerdict.NOT_COVERED;
    }
    if (!rules.addressChangeAllowedStatuses().contains(order.status())) {
      return ActionVerdict.REFUSED;
    }
    if (!usableAddress(newAddress) || !fromTheMessage(newAddress, messageText)) {
      return ActionVerdict.NEEDS_INFO;
    }
    return ActionVerdict.ALLOWED;
  }

  /** Longest address accepted. */
  static final int MAX_LENGTH = 200;

  /** Shortest address accepted, after normalising. */
  static final int MIN_LENGTH = 10;

  private static final Pattern MARKER = Pattern.compile(
      "\\b(house|road|rd|flat|block|sector|lane|area|avenue|street|holding|bari|basha|rasta)\\b"
          + "|বাড়ি|বাসা|রোড|সড়ক|ব্লক|সেক্টর|ফ্ল্যাট",
      Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
  private static final Pattern DIGIT = Pattern.compile("[0-9০-৯]");
  /** The phone pattern of {@code agent.PhoneFinder}: a Bangladeshi mobile number in any common form. */
  private static final Pattern PHONE =
      Pattern.compile("(?<![\\d+])(?:\\+?\\s?88[\\s-]?)?0?[\\s-]?1[3-9](?:[\\s-]?\\d){8}(?!\\d)");
  private static final Pattern WEB = Pattern.compile(
      "https?://|www\\.|@|\\b[a-z0-9-]+\\.(com|net|org|info|io|xyz|bd|co|me|app|link|ly|site|online|top|"
          + "example|biz|ru|cn|tk)\\b",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern MARKUP = Pattern.compile("[<>{}\\[\\]`]");

  /**
   * Looks like a whole delivery address, and is safe to write back to the customer (code review U5
   * #3 and #5): long enough, at least two parts, a house/road number or marker word, and no phone
   * number, link, e-mail or markup.
   */
  static boolean usableAddress(String newAddress) {
    String a = normalise(newAddress);
    if (a.length() < MIN_LENGTH || newAddress.strip().length() > MAX_LENGTH) {
      return false;
    }
    if (a.split("[,\\s]+").length < 2) {
      return false;
    }
    if (!DIGIT.matcher(a).find() && !MARKER.matcher(a).find()) {
      return false;
    }
    return !PHONE.matcher(newAddress).find() && !WEB.matcher(a).find() && !MARKUP.matcher(a).find();
  }

  /** The address appears in the customer's own words, ignoring case and spacing (U5 Q5). */
  static boolean fromTheMessage(String newAddress, String messageText) {
    String address = normalise(newAddress);
    return !address.isEmpty() && normalise(messageText).contains(address);
  }

  static String normalise(String s) {
    return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").replaceAll(" ?, ?", ",").strip();
  }
}
