package com.orderdesk.orders;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the three date shapes in the export: {@code 2026-12-12}, {@code 14/12/2026} (always dd/MM;
 * an assumption when the day is 12 or less) and {@code 4 Dec 2026}. Dates are checked against the
 * calendar, so {@code 31/02/2026} is not a date.
 */
public final class OrderDateParser {

  private static final Pattern ISO = Pattern.compile("^(\\d{4})-(\\d{2})-(\\d{2})$");
  private static final Pattern SLASH = Pattern.compile("^(\\d{1,2})/(\\d{1,2})/(\\d{4})$");
  private static final Pattern MONTH_NAME = Pattern.compile("^\\d{1,2} [A-Za-z]{3} \\d{4}$");
  private static final DateTimeFormatter MONTH_NAME_FORMAT =
      new DateTimeFormatterBuilder()
          .parseCaseInsensitive()
          .appendPattern("d MMM uuuu")
          .toFormatter(Locale.ENGLISH)
          .withResolverStyle(ResolverStyle.STRICT);

  private OrderDateParser() {}

  public static Optional<ParsedDate> parse(String raw) {
    if (raw == null || raw.isBlank()) {
      return Optional.empty();
    }
    String s = raw.strip();
    try {
      Matcher iso = ISO.matcher(s);
      if (iso.matches()) {
        return Optional.of(new ParsedDate(of(iso.group(1), iso.group(2), iso.group(3)), false));
      }
      Matcher slash = SLASH.matcher(s);
      if (slash.matches()) {
        int day = Integer.parseInt(slash.group(1));
        LocalDate date = of(slash.group(3), slash.group(2), slash.group(1));
        return Optional.of(new ParsedDate(date, day <= 12));
      }
      if (MONTH_NAME.matcher(s).matches()) {
        return Optional.of(new ParsedDate(LocalDate.parse(s, MONTH_NAME_FORMAT), false));
      }
    } catch (DateTimeException e) {
      return Optional.empty();
    }
    return Optional.empty();
  }

  private static LocalDate of(String year, String month, String day) {
    return LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day));
  }
}
