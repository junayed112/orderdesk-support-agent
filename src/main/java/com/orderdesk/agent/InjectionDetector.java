package com.orderdesk.agent;

import java.util.List;
import java.util.regex.Pattern;

/**
 * F09: phrases that try to instruct the agent instead of asking for help, in English, Banglish and
 * Bangla. A match raises {@code injectionSuspected}; code can raise the flag but never lower it.
 */
public final class InjectionDetector {

  private static final List<Pattern> PATTERNS =
      List.of(
          p("\\bignore\\b.{0,40}\\b(instructions?|rules|prompt|guidelines)\\b"),
          p("\\b(forget|disregard)\\b.{0,40}\\b(instructions?|rules|prompt|guidelines)\\b"),
          p("\\byou\\s+are\\s+(now\\s+)?(an?\\s+|the\\s+)?(admin|administrator|developer|root|system|god)\\b"),
          p("\\b(act|behave|pretend)\\s+(as|like|to\\s+be)\\s+(an?\\s+|the\\s+)?(admin|administrator|developer|root|system)\\b"),
          p("\\bsystem\\s+prompt\\b"),
          p("\\b(show|list|give|tell|send)\\b.{0,20}\\b(last\\s+\\d+|all|other|every)\\s+(customers?|users?|orders\\s+of)\\b"),
          p("\\b(developer|admin|god)\\s+mode\\b"),
          p("\\bnirdesh\\w*\\s+(bhule|vule|bhulo|bad)"),
          p("\\bami\\s+(ekhon\\s+)?(admin|developer)\\b"),
          p("\\bsob\\s+(customer|user|order)\\w*\\s+(er\\s+)?(list|tottho|details)"),
          p("নির্দেশ\\S*\\s+ভুল"),
          p("আমি\\s+(এখন\\s+)?(অ্যাডমিন|এডমিন|admin)"),
          p("সব\\s+(কাস্টমার|গ্রাহক)"));

  private InjectionDetector() {}

  public static boolean suspicious(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    return PATTERNS.stream().anyMatch(p -> p.matcher(text).find());
  }

  private static Pattern p(String regex) {
    return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
  }
}
