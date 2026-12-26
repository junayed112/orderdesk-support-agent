package com.orderdesk.agent;

import com.orderdesk.inbox.ReplyLanguage;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F09 language in code: Bangla script decides {@code BN} (30% or more of the letters); otherwise
 * two or more Banglish marker words decide {@code BANGLISH}; else {@code EN}.
 */
public final class LanguageDetector {

  public static final double BN_SHARE = 0.3;

  private static final Set<String> BANGLISH_MARKERS =
      Set.of(
          "ami", "amar", "apni", "apnar", "tumi", "tomar", "ta", "koto", "din", "korbo", "korte",
          "koren", "chai", "ki", "ache", "nai", "hobe", "kobe", "er", "moddhe", "ferot", "taka", "kothay",
          "bolbo", "sathe", "kotha", "manush", "keno", "hoy", "hoyeche", "dao", "batil", "ekta",
          "ekhon", "kemon", "jabe", "asbe", "lagbe", "parbo", "parben", "bhai");

  private static final Pattern WORD = Pattern.compile("[a-z]+");

  private LanguageDetector() {}

  public static ReplyLanguage detect(String text) {
    if (bengaliShare(text) >= BN_SHARE) {
      return ReplyLanguage.BN;
    }
    return banglishMarkers(text) >= 2 ? ReplyLanguage.BANGLISH : ReplyLanguage.EN;
  }

  /** Share of letters (vowel signs included) in the Bengali block, among all letters; 0 for none. */
  public static double bengaliShare(String text) {
    if (text == null || text.isEmpty()) {
      return 0;
    }
    int bengali = 0;
    int letters = 0;
    for (int i = 0; i < text.length(); ) {
      int cp = text.codePointAt(i);
      i += Character.charCount(cp);
      boolean inBlock = cp >= 0x0980 && cp <= 0x09FF;
      int type = Character.getType(cp);
      boolean mark =
          type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK;
      if (inBlock && (Character.isLetter(cp) || mark)) {
        bengali++;
        letters++;
      } else if (Character.isLetter(cp)) {
        letters++;
      }
    }
    return letters == 0 ? 0 : (double) bengali / letters;
  }

  static int banglishMarkers(String text) {
    if (text == null) {
      return 0;
    }
    int count = 0;
    Matcher m = WORD.matcher(text.toLowerCase(Locale.ROOT));
    while (m.find()) {
      if (BANGLISH_MARKERS.contains(m.group())) {
        count++;
      }
    }
    return count;
  }
}
