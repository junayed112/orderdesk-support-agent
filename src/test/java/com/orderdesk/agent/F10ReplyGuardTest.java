package com.orderdesk.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.scope.CustomerScope;
import java.util.List;
import org.junit.jupiter.api.Test;

/** F10 post-checks in code, before a model reply is sent (U4-I3). */
class F10ReplyGuardTest {

  private final ReplyGuard guard = new ReplyGuard(600);

  private static ReplyFacts facts(ReplyLanguage language, CustomerScope scope, ReplyKind kind) {
    return new ReplyFacts(kind, language, null,
        PolicyFacts.of(scope.policy(), scope.orders()),
        PolicyFacts.mayStateWarrantyDuration(scope.policy().rules()), scope.policy().label());
  }

  private GuardResult check(String text, ReplyLanguage language, CustomerScope scope) {
    return guard.check(text, facts(language, scope, ReplyKind.POLICY_ANSWER), scope);
  }

  private static void fails(GuardResult r, String code) {
    assertThat(r.passed()).isFalse();
    assertThat(r.failures()).anyMatch(f -> f.startsWith(code));
  }

  @Test
  void e03CorrectBanglishAnswerPasses() {
    GuardResult r = check("Cotton kurti ta delivery-r 10 din er moddhe return korte parben.", ReplyLanguage.BANGLISH,
        AgentTestData.aurora002());
    assertThat(r.passed()).as(r.failures().toString()).isTrue();
  }

  @Test
  void theOldSevenDayRuleFailsForAKurti() {
    fails(check("Kurti 7 din er moddhe return korte parben.", ReplyLanguage.BANGLISH, AgentTestData.aurora002()),
        "UNSUPPORTED_DAY_COUNT");
    fails(check("You can return it within 7 days.", ReplyLanguage.EN, AgentTestData.aurora002()),
        "UNSUPPORTED_DAY_COUNT");
  }

  @Test
  void dayCountsInBanglaDigitsAndRangesAreChecked() {
    assertThat(check("কুর্তি ডেলিভারির ১০ দিনের মধ্যে ফেরত দেওয়া যাবে।", ReplyLanguage.BN, AgentTestData.aurora002())
        .passed()).isTrue();
    fails(check("কুর্তি ৭ দিনের মধ্যে ফেরত দেওয়া যাবে।", ReplyLanguage.BN, AgentTestData.aurora002()),
        "UNSUPPORTED_DAY_COUNT");
    assertThat(check("Delivery takes 2-3 days in Dhaka.", ReplyLanguage.EN, AgentTestData.greenleaf001()).passed())
        .isTrue();
  }

  @Test
  void anOrderIdOutsideTheScopeFails() {
    fails(check("Your ORD-1033 has shipped.", ReplyLanguage.EN, AgentTestData.aurora002()), "FOREIGN_ORDER_ID");
    fails(check("Your order ref ORD 2001 is on its way.", ReplyLanguage.EN, AgentTestData.aurora002()),
        "FOREIGN_ORDER_ID");
    assertThat(check("Your ORD-2002 was delivered.", ReplyLanguage.EN, AgentTestData.aurora002()).passed()).isTrue();
  }

  @Test
  void anotherPhoneNumberFails() {
    fails(check("Please call 01711000009 for help.", ReplyLanguage.EN, AgentTestData.aurora002()), "OTHER_PHONE");
    fails(check("Her number is +880 1711-000001.", ReplyLanguage.EN, AgentTestData.aurora002()), "OTHER_PHONE");
    assertThat(check("We will message you on +8801711000002.", ReplyLanguage.EN, AgentTestData.aurora002()).passed())
        .isTrue();
  }

  @Test
  void aWarrantyDurationFailsWhereThePolicyForbidsIt() {
    CustomerScope bytekart = AgentTestData.bytekart003();
    fails(check("Yes, the monitor has a 2 year warranty.", ReplyLanguage.EN, bytekart), "WARRANTY_DURATION");
    fails(check("Warranty 24 months.", ReplyLanguage.EN, bytekart), "WARRANTY_DURATION");
    fails(check("Monitor e 2 bochor warranty ache.", ReplyLanguage.BANGLISH, bytekart), "WARRANTY_DURATION");
    fails(check("মনিটরে ২ বছরের ওয়ারেন্টি আছে।", ReplyLanguage.BN, bytekart), "WARRANTY_DURATION");
    assertThat(check("The warranty is as printed on the box.", ReplyLanguage.EN, bytekart).passed()).isTrue();
  }

  @Test
  void aBnReplyMustBeInBanglaScript() {
    fails(check("Your honey order is on its way.", ReplyLanguage.BN, AgentTestData.greenleaf001()), "WRONG_SCRIPT");
    assertThat(check("আপনার মধুর অর্ডারটি ঢাকায় ২-৩ দিনের মধ্যে পৌঁছাবে।", ReplyLanguage.BN,
        AgentTestData.greenleaf001()).passed()).isTrue();
  }

  @Test
  void blankOrTooLongFails() {
    fails(check("   ", ReplyLanguage.EN, AgentTestData.aurora002()), "LENGTH");
    fails(check("a".repeat(601), ReplyLanguage.EN, AgentTestData.aurora002()), "LENGTH");
  }

  @Test
  void everyFailureIsReported() {
    GuardResult r = check("ORD-1033: 2 year warranty, call 01711000009, return in 9 days", ReplyLanguage.EN,
        AgentTestData.bytekart003());
    assertThat(r.failures()).extracting(f -> f.split(":")[0])
        .contains("FOREIGN_ORDER_ID", "OTHER_PHONE", "WARRANTY_DURATION", "UNSUPPORTED_DAY_COUNT");
  }

  @Test
  void factsWithNoNumbersAllowNoDayCounts() {
    ReplyFacts none = new ReplyFacts(ReplyKind.GENERAL, ReplyLanguage.EN, null, List.of(), true, null);
    assertThat(guard.check("We will reply within 3 days.", none, AgentTestData.aurora002()).passed()).isFalse();
  }
}
