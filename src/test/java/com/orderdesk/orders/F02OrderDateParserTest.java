package com.orderdesk.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Plan case 2: the date formats in orders.csv; slash dates are dd/MM. */
class F02OrderDateParserTest {

  @ParameterizedTest
  @CsvSource({
    "2026-12-12,  2026-12-12, false",
    "14/12/2026,  2026-12-14, false", // day > 12 proves dd/MM: not an assumption
    "07/12/2026,  2026-12-07, true", // ambiguous: assumed dd/MM
    "12/12/2026,  2026-12-12, true",
    "4 Dec 2026,  2026-12-04, false",
    "04 Dec 2026, 2026-12-04, false",
    "15 Dec 2026, 2026-12-15, false",
    "' 2026-12-01 ', 2026-12-01, false"
  })
  void parsesTheFormatsFoundInTheExport(String raw, LocalDate expected, boolean assumed) {
    assertThat(OrderDateParser.parse(raw)).contains(new ParsedDate(expected, assumed));
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(
      strings = {
        "13/13/2026",
        "31/02/2026",
        "2026-02-30",
        "Dec 4",
        "2026/12/04",
        "4 Decem 2026",
        "yesterday"
      })
  void rejectsWhatCannotBeADate(String raw) {
    assertThat(OrderDateParser.parse(raw)).isEmpty();
  }
}
