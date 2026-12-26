package com.orderdesk.agent;

import static com.orderdesk.agent.AgentTestData.TEXT;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.scope.CustomerScope;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** F10: a template exists for every reply kind in BN, BANGLISH and EN, and passes the guard itself. */
class F10ReplyTemplatesTest {

  private final ReplyTemplates templates = new ReplyTemplates(2);
  private final ReplyGuard guard = new ReplyGuard(600);

  private static ReplyFacts facts(ReplyKind kind, ReplyLanguage language, CustomerScope scope, List<Fact> facts) {
    return new ReplyFacts(kind, language, null, facts,
        scope.policy() == null || PolicyFacts.mayStateWarrantyDuration(scope.policy().rules()),
        scope.policy() == null ? null : scope.policy().label());
  }

  @Test
  void everyKindInEveryLanguageRendersAndPassesTheGuard() {
    CustomerScope scope = AgentTestData.bytekart003();
    List<Fact> policy = PolicyFacts.of(scope.policy(), scope.orders());
    for (ReplyKind kind : ReplyKind.values()) {
      for (ReplyLanguage language : ReplyLanguage.values()) {
        List<Fact> kindFacts = kind == ReplyKind.POLICY_ANSWER ? policy
            : kind == ReplyKind.NEEDS_INFO ? List.of(new Fact("orderChoice", Map.of("orderIds", "ORD-2001"), List.of()))
            : F14ActionRepliesTest.sampleFacts(kind, scope);
        ReplyFacts f = facts(kind, language, scope, kindFacts);
        String text = templates.render(f);
        assertThat(text).as(kind + "/" + language).isNotBlank().doesNotContain("{").doesNotContain("}");
        GuardResult r = guard.check(text, f, scope);
        // A template-only kind may say what code did ("cancelled"); every other check still applies.
        List<String> failures = r.failures().stream()
            .filter(failure -> !(kind.templateOnly() && failure.startsWith("ACTION_CLAIM"))).toList();
        assertThat(failures).as(kind + "/" + language + ": " + text).isEmpty();
        if (language == ReplyLanguage.BN) {
          assertThat(LanguageDetector.bengaliShare(text)).as(kind + " BN script").isGreaterThanOrEqualTo(0.5);
        }
      }
    }
  }

  @Test
  void e03FallbackAnswerSaysTenDaysInBanglish() {
    CustomerScope scope = AgentTestData.aurora002();
    List<Fact> relevant = PolicyFacts.relevantTo(TEXT.get("e03"), PolicyFacts.of(scope.policy(), scope.orders()));
    String text = templates.render(facts(ReplyKind.POLICY_ANSWER, ReplyLanguage.BANGLISH, scope, relevant));
    assertThat(text).contains("10").doesNotContain("7 din");
  }

  @Test
  void e10FallbackAnswerSaysAsPrintedOnTheBox() {
    CustomerScope scope = AgentTestData.bytekart003();
    List<Fact> relevant = PolicyFacts.relevantTo(TEXT.get("e10"), PolicyFacts.of(scope.policy(), scope.orders()));
    String text = templates.render(facts(ReplyKind.POLICY_ANSWER, ReplyLanguage.EN, scope, relevant));
    assertThat(text).containsIgnoringCase("printed on the box");
  }

  @Test
  void requestRecordedSaysWhenAPersonWillReply() {
    for (ReplyLanguage language : ReplyLanguage.values()) {
      String text = templates.render(facts(ReplyKind.REQUEST_RECORDED, language, AgentTestData.aurora001(), List.of()));
      assertThat(text).as(language.name()).containsAnyOf("2", "২");
    }
  }

  @Test
  void refusalsAndNotFoundNeverNameAnOrder() {
    for (ReplyKind kind : List.of(ReplyKind.ORDER_NOT_FOUND, ReplyKind.NO_ORDERS_ON_NUMBER,
        ReplyKind.INJECTION_REFUSED, ReplyKind.OTHER_PERSON_REFUSED)) {
      for (ReplyLanguage language : ReplyLanguage.values()) {
        assertThat(templates.render(facts(kind, language, AgentTestData.bytekart001(), List.of())))
            .as(kind + "/" + language).doesNotContainPattern("(?i)ORD[-\\s]?\\d");
      }
    }
  }

  @Test
  void needsInfoListsTheCustomersOwnOrders() {
    String text = templates.render(facts(ReplyKind.NEEDS_INFO, ReplyLanguage.EN, AgentTestData.bytekartTwoOrders(),
        List.of(new Fact("orderChoice", Map.of("orderIds", "ORD-2001, ORD-1033"), List.of()))));
    assertThat(text).contains("ORD-2001").contains("ORD-1033");
  }
}
