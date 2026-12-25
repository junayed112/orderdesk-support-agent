package com.orderdesk.orders;

import java.util.Optional;
import java.util.regex.Pattern;

/** Turns the phone shapes in the export into E.164 Bangladesh mobile numbers. */
public final class PhoneNormalizer {

  private static final Pattern E164 = Pattern.compile("^\\+8801[3-9]\\d{8}$");

  private PhoneNormalizer() {}

  /**
   * Accepts {@code +8801XXXXXXXXX}, {@code 8801XXXXXXXXX} and {@code 01XXXXXXXXX}, with spaces or
   * dashes anywhere. Anything else (landlines, foreign numbers, wrong length, letters) is empty.
   */
  public static Optional<String> normalize(String raw) {
    if (raw == null) {
      return Optional.empty();
    }
    String digits = raw.strip().replace(" ", "").replace("-", "");
    String candidate;
    if (digits.startsWith("+")) {
      candidate = digits;
    } else if (digits.startsWith("880")) {
      candidate = "+" + digits;
    } else if (digits.startsWith("0")) {
      candidate = "+88" + digits;
    } else {
      return Optional.empty();
    }
    return E164.matcher(candidate).matches() ? Optional.of(candidate) : Optional.empty();
  }
}
