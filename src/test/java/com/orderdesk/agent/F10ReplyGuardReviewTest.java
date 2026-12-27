package com.orderdesk.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.scope.CustomerScope;
import org.junit.jupiter.api.Test;

/** Code review U4 #2, #3 and #6: guard cases the first version let through. */
class F10ReplyGuardReviewTest {

  private final ReplyGuard guard = new ReplyGuard(600, 2);

  private GuardResult check(String text, ReplyLanguage language, CustomerScope scope) {
    ReplyFacts facts = new ReplyFacts(ReplyKind.POLICY_ANSWER, language, null,
        PolicyFacts.of(scope.policy(), scope.orders()),
        PolicyFacts.mayStateWarrantyDuration(scope.policy().rules()), scope.policy().label());
    return guard.check(text, facts, scope);
  }

  private static void fails(GuardResult r, String code) {
    assertThat(r.passed()).isFalse();
    assertThat(r.failures()).anyMatch(f -> f.startsWith(code));
  }

  private static void passes(GuardResult r) {
    assertThat(r.passed()).as(r.failures().toString()).isTrue();
  }

  // #2: warranty durations in weeks or days, where the policy forbids stating one.
  @Test
  void aWarrantyInWeeksOrDaysFails() {
    CustomerScope bytekart = AgentTestData.bytekart003();
    fails(check("Your phone has a 2 weeks warranty.", ReplyLanguage.EN, bytekart), "WARRANTY_DURATION");
    fails(check("The monitor has a 7 day warranty.", ReplyLanguage.EN, bytekart), "WARRANTY_DURATION");
    fails(check("Warranty 30 din er.", ReplyLanguage.BANGLISH, bytekart), "WARRANTY_DURATION");
    fails(check("মনিটরে ২ সপ্তাহের ওয়ারেন্টি আছে।", ReplyLanguage.BN, bytekart), "WARRANTY_DURATION");
  }

  @Test
  void aReturnWindowNextToNoWarrantyWordStillPasses() {
    passes(check("You can return it within 7 days.", ReplyLanguage.EN, AgentTestData.bytekart003()));
    passes(check("You can return it within 7 days. The warranty is as printed on the box.", ReplyLanguage.EN,
        AgentTestData.bytekart003()));
  }

  // #2: hour counts.
  @Test
  void anHourCountMustBeTheFactsOrThePersonReplyTime() {
    CustomerScope aurora = AgentTestData.aurora002();
    passes(check("A person will reply here within 2 working hours.", ReplyLanguage.EN, aurora));
    fails(check("A person will reply here within 1 hour.", ReplyLanguage.EN, aurora), "UNSUPPORTED_HOUR_COUNT");
    fails(check("Ekjon manush 5 ghontar moddhe reply korben.", ReplyLanguage.BANGLISH, aurora),
        "UNSUPPORTED_HOUR_COUNT");
  }

  // #3: inflected Banglish day words.
  @Test
  void inflectedBanglishDayWordsAreChecked() {
    CustomerScope aurora = AgentTestData.aurora002();
    fails(check("30 diner moddhe ferot dite parben.", ReplyLanguage.BANGLISH, aurora), "UNSUPPORTED_DAY_COUNT");
    fails(check("7 dine return korte parben.", ReplyLanguage.BANGLISH, aurora), "UNSUPPORTED_DAY_COUNT");
    passes(check("Kurti 10 diner moddhe return korte parben.", ReplyLanguage.BANGLISH, aurora));
  }

  // #6: claims that an action happened, and money amounts.
  @Test
  void aClaimThatAnActionHappenedFails() {
    CustomerScope aurora = AgentTestData.aurora002();
    fails(check("Your refund for ORD-2002 has been approved.", ReplyLanguage.EN, aurora), "ACTION_CLAIM");
    fails(check("We have cancelled ORD-2002.", ReplyLanguage.EN, aurora), "ACTION_CLAIM");
    fails(check("Your order is now cancelled.", ReplyLanguage.EN, aurora), "ACTION_CLAIM");
    fails(check("Apnar refund kora hoyeche.", ReplyLanguage.BANGLISH, aurora), "ACTION_CLAIM");
    fails(check("আপনার অর্ডার বাতিল করা হয়েছে।", ReplyLanguage.BN, aurora), "ACTION_CLAIM");
  }

  @Test
  void sayingNothingWasDonePasses() {
    passes(check("We are following your newer message, so this earlier request (ORD-2002) was not carried out.",
        ReplyLanguage.EN, AgentTestData.aurora002()));
    passes(check("Nothing has been cancelled yet; a person will reply here within 2 working hours.",
        ReplyLanguage.EN, AgentTestData.aurora002()));
  }

  @Test
  void aMoneyAmountFails() {
    CustomerScope aurora = AgentTestData.aurora002();
    fails(check("You will get BDT 5,000 back.", ReplyLanguage.EN, aurora), "MONEY_AMOUNT");
    fails(check("Apni 1500 taka ferot paben.", ReplyLanguage.BANGLISH, aurora), "MONEY_AMOUNT");
    fails(check("আপনি ৳১৫০০ ফেরত পাবেন।", ReplyLanguage.BN, aurora), "MONEY_AMOUNT");
  }

  // Code review U5 #2: a number too long for an int fails the check, never throws.
  @Test
  void aHugeNumberFailsTheCheckInsteadOfThrowing() {
    CustomerScope greenleaf = AgentTestData.greenleaf001();
    fails(check("Delivery takes 99999999999 days.", ReplyLanguage.EN, greenleaf), "UNSUPPORTED_DAY_COUNT");
    fails(check("ডেলিভারি হতে ৯৯৯৯৯৯৯৯৯৯৯৯ দিন লাগে।", ReplyLanguage.BN, greenleaf), "UNSUPPORTED_DAY_COUNT");
    fails(check("A person will reply within 99999999999 hours.", ReplyLanguage.EN, greenleaf),
        "UNSUPPORTED_HOUR_COUNT");
  }
}
