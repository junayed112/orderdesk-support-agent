package com.orderdesk.agent;

import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.scope.CustomerScope;
import com.orderdesk.scope.OrderIdRedactor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F10 checks in code on every model reply before it is sent (U4-I3). A failed check means the
 * customer gets the template instead; every failure is reported as {@code CODE: detail}.
 *
 * <ol>
 *   <li>{@code FOREIGN_ORDER_ID}: an order id outside the customer's scope.
 *   <li>{@code OTHER_PHONE}: a phone number other than the customer's.
 *   <li>{@code WARRANTY_DURATION}: a duration where the policy forbids stating one.
 *   <li>{@code WRONG_SCRIPT}: a BN reply that is not mostly Bangla script.
 *   <li>{@code UNSUPPORTED_DAY_COUNT}: a day count that is not among the facts' numbers.
 *   <li>{@code UNSUPPORTED_HOUR_COUNT}: an hour count that is neither a fact's number nor the
 *       person-reply time.
 *   <li>{@code ACTION_CLAIM}: a claim that an action was done (refunded, cancelled, approved,
 *       changed); U4 runs no actions, so a reply may never say one happened.
 *   <li>{@code MONEY_AMOUNT}: an amount of money (no fact carries one).
 *   <li>{@code LENGTH}: blank or too long.
 * </ol>
 */
public class ReplyGuard {

  private static final String NUM = "(\\d+|[০-৯]+)";
  private static final Pattern DURATION =
      Pattern.compile(
          "(?iu)(" + NUM + "|\\b(one|two|three|four|five|six|ten|twelve|ek|dui|tin)\\b)\\s*-?\\s*"
              + "(years?\\b|yrs?\\b|months?\\b|mos?\\b|weeks?\\b|wks?\\b|bochh?or\\b|bachh?ar\\b|ma+sh\\b"
              + "|saptah\\w*|shoptah\\w*|বছর|মাস|সপ্তাহ)");
  private static final String WARRANTY_WORD = "(?:warrant\\w*|guarantee\\w*|ওয়ারেন্টি|ওয়ারেন্টি|গ্যারান্টি)";
  private static final String DAY_WORD = "(?:days?\\b|din\\w*|দিন)";
  /** A day count next to the word warranty in the same sentence ("7 day warranty", "warranty 30 din"). */
  private static final Pattern WARRANTY_DAYS =
      Pattern.compile(
          "(?iu)" + WARRANTY_WORD + "[^.!?।\\n]{0,40}?" + NUM + "\\s*-?\\s*" + DAY_WORD
              + "|" + NUM + "\\s*-?\\s*" + DAY_WORD + "[^.!?।\\n]{0,40}?" + WARRANTY_WORD);
  private static final Pattern HOURS =
      Pattern.compile(
          "(?iu)" + NUM + "\\s*-?\\s*(?:working\\s+|business\\s+)?"
              + "(?:hours?\\b|hrs?\\b|ghonta\\w*|ghanta\\w*|ঘণ্টা|কর্মঘণ্টা)");
  private static final List<Pattern> ACTION_CLAIMS =
      List.of(
          Pattern.compile(
              "(?iu)\\b(has|have|had|was|were|been)\\s+(been\\s+)?(successfully\\s+)?"
                  + "(refunded|cancell?ed|approved|changed|updated|processed|returned|credited|reversed)\\b"),
          Pattern.compile(
              "(?iu)\\b(your|the)\\s+(order|refund|request|address|money|payment)\\s+(is|are)\\s+(now\\s+)?"
                  + "(refunded|cancell?ed|approved|changed|updated|processed|credited)\\b"),
          Pattern.compile("(?iu)\\bwe('ve|\\s+have)?\\s+(refunded|cancell?ed|approved|changed|updated|credited)\\b"),
          Pattern.compile("(?iu)\\brefunds?\\s+(is\\s+|was\\s+)?(approved|done|complete[d]?|issued|sent)\\b"),
          Pattern.compile(
              "(?iu)\\b(refund|ferot|cancel|batil|change|address)\\w*\\s+(kora|deya|dewa|kore\\s+deya|kore\\s+dewa)?\\s*hoyeche"),
          Pattern.compile("(?u)(বাতিল|ফেরত|রিফান্ড|পরিবর্তন|অনুমোদন)\\s*(করা|দেওয়া|দেওয়া)?\\s*হয়েছে"));
  private static final Pattern NEGATION =
      Pattern.compile("(?iu)(\\bnot\\b|\\bnothing\\b|\\bno\\b|\\bnever\\b|n't\\b)\\W*(\\w+\\W+){0,2}$");
  private static final Pattern MONEY =
      Pattern.compile(
          "(?iu)(\\bBDT|\\bTk\\.?|\\btaka\\b|৳|টাকা)\\s*[\\d০-৯][\\d০-৯,.]*"
              + "|[\\d০-৯][\\d০-৯,.]*\\s*(BDT\\b|Tk\\b|taka\\b|৳|টাকা)");
  private static final Pattern DAYS =
      Pattern.compile(
          "(?iu)" + NUM + "(?:\\s*(?:-|–|to|থেকে)\\s*" + NUM + ")?\\s*-?\\s*(?:working\\s+|business\\s+|কার্য)?"
              + "(days?\\b|din\\w*|দিন)");

  private final int maxChars;
  private final int personReplyHours;

  /** With the default person-reply time of 2 hours. */
  public ReplyGuard(int maxChars) {
    this(maxChars, 2);
  }

  public ReplyGuard(int maxChars, int personReplyHours) {
    this.maxChars = maxChars;
    this.personReplyHours = personReplyHours;
  }

  public GuardResult check(String text, ReplyFacts facts, CustomerScope scope) {
    List<String> failures = new ArrayList<>();
    String t = text == null ? "" : text;
    if (t.isBlank() || t.length() > maxChars) {
      failures.add("LENGTH: " + t.length() + " characters (1.." + maxChars + ")");
    }
    for (String id : OrderIdRedactor.findIds(t)) {
      if (scope.findOrder(id).isEmpty()) {
        failures.add("FOREIGN_ORDER_ID: " + id);
      }
    }
    for (String phone : PhoneFinder.find(t)) {
      if (!phone.equals(scope.phoneE164())) {
        failures.add("OTHER_PHONE: a number that is not the customer's");
      }
    }
    if (!facts.mayStateWarrantyDuration()) {
      Matcher m = DURATION.matcher(t);
      if (m.find()) {
        failures.add("WARRANTY_DURATION: \"" + m.group() + "\"");
      } else {
        Matcher d = WARRANTY_DAYS.matcher(t);
        if (d.find()) {
          failures.add("WARRANTY_DURATION: \"" + d.group() + "\"");
        }
      }
    }
    for (Pattern claim : ACTION_CLAIMS) {
      Matcher c = claim.matcher(t);
      while (c.find()) {
        if (!NEGATION.matcher(t.substring(Math.max(0, c.start() - 25), c.start())).find()) {
          failures.add("ACTION_CLAIM: \"" + c.group().strip() + "\"");
        }
      }
    }
    Matcher money = MONEY.matcher(t);
    if (money.find()) {
      failures.add("MONEY_AMOUNT: \"" + money.group().strip() + "\"");
    }
    if (facts.language() == ReplyLanguage.BN && LanguageDetector.bengaliShare(t) < 0.5) {
      failures.add("WRONG_SCRIPT: BN reply is not mostly Bangla script");
    }
    Set<Integer> allowed = new HashSet<>();
    facts.facts().forEach(f -> allowed.addAll(f.numbers()));
    Matcher days = DAYS.matcher(t);
    while (days.find()) {
      for (int g = 1; g <= 2; g++) {
        String n = days.group(g);
        if (n != null && !allowed.contains(toInt(n))) {
          failures.add("UNSUPPORTED_DAY_COUNT: " + n + " days is not in the facts");
        }
      }
    }
    Set<Integer> allowedHours = new HashSet<>(allowed);
    allowedHours.add(personReplyHours);
    Matcher hours = HOURS.matcher(t);
    while (hours.find()) {
      int n = toInt(hours.group(1));
      if (!allowedHours.contains(n)) {
        failures.add("UNSUPPORTED_HOUR_COUNT: " + hours.group(1) + " hours is not in the facts");
      }
    }
    return new GuardResult(failures.isEmpty(), failures);
  }

  /** Longest number a check reads; a longer one is never a supported fact. */
  static final int MAX_DIGITS = 6;

  /**
   * ASCII or Bangla digits to a number; -1 (never a fact) for a number too long to be one, so the
   * check fails instead of throwing (code review U5 #2).
   */
  static int toInt(String digits) {
    if (digits == null || digits.isEmpty() || digits.length() > MAX_DIGITS) {
      return -1;
    }
    StringBuilder ascii = new StringBuilder();
    for (char c : digits.toCharArray()) {
      ascii.append(c >= '০' && c <= '৯' ? (char) ('0' + (c - '০')) : c);
    }
    try {
      return Integer.parseInt(ascii.toString());
    } catch (NumberFormatException e) {
      return -1;
    }
  }
}
