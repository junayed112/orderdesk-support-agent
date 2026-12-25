package com.orderdesk.orders;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Plan case 1: the four phone shapes in orders.csv, and what must be rejected. */
class F02PhoneNormalizerTest {

  @ParameterizedTest
  @CsvSource({
    "+8801711000001, +8801711000001",
    "01711000001,    +8801711000001",
    "8801711000003,  +8801711000003",
    "01711-000001,   +8801711000001",
    "01739-673100,   +8801739673100",
    "' 01716252221 ', +8801716252221",
    "+880 1716-252221, +8801716252221"
  })
  void normalisesTheShapesFoundInTheExport(String raw, String expected) {
    assertThat(PhoneNormalizer.normalize(raw)).contains(expected);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(
      strings = {
        "12345", // too short
        "0171100000", // 10 digits
        "017110000012", // 12 digits
        "+14155550100", // not Bangladesh
        "01211000001", // operator digit 2 is not a mobile prefix
        "029876543", // Dhaka landline
        "01711OOOOO1", // letters
        "+88017110000011" // too long
      })
  void rejectsWhatIsNotABangladeshMobile(String raw) {
    assertThat(PhoneNormalizer.normalize(raw)).isEmpty();
  }
}
