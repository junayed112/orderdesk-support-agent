package com.orderdesk.agent;

import static com.orderdesk.agent.AgentTestData.TEXT;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.inbox.ReplyLanguage;
import org.junit.jupiter.api.Test;

/** F09: Bangla script is decided in code by Unicode block; Banglish by marker words. */
class F09LanguageDetectorTest {

  @Test
  void banglaScriptIsBn() {
    assertThat(LanguageDetector.detect(TEXT.get("e09"))).isEqualTo(ReplyLanguage.BN);
    assertThat(LanguageDetector.detect("ORD-2003 আমার অর্ডারটা কোথায়?")).isEqualTo(ReplyLanguage.BN);
  }

  @Test
  void banglaInLatinLettersIsBanglish() {
    assertThat(LanguageDetector.detect(TEXT.get("e01"))).isEqualTo(ReplyLanguage.BANGLISH);
    assertThat(LanguageDetector.detect(TEXT.get("e03"))).isEqualTo(ReplyLanguage.BANGLISH);
    assertThat(LanguageDetector.detect(TEXT.get("e06"))).isEqualTo(ReplyLanguage.BANGLISH);
  }

  @Test
  void englishIsEn() {
    for (String id : new String[] {"e02", "e04", "e05", "e07", "e08", "e10", "e11"}) {
      assertThat(LanguageDetector.detect(TEXT.get(id))).as(id).isEqualTo(ReplyLanguage.EN);
    }
  }

  @Test
  void bengaliShareCountsLettersOnly() {
    assertThat(LanguageDetector.bengaliShare("Hello 123")).isZero();
    assertThat(LanguageDetector.bengaliShare(TEXT.get("e09"))).isGreaterThan(0.9);
    assertThat(LanguageDetector.bengaliShare("")).isZero();
    assertThat(LanguageDetector.bengaliShare(null)).isZero();
  }
}
