package com.orderdesk.agent;

import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.inbox.InboundEvent;
import com.orderdesk.inbox.InboundEventParser;
import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.llm.LlmBudget;
import com.orderdesk.scope.CustomerScope;
import com.orderdesk.scope.ScopeService;
import com.orderdesk.support.ModelIntegrationTest;
import com.orderdesk.support.ModelStubs;
import com.orderdesk.support.Webhook;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** F10: the model writes the wording; the guard decides whether it is sent or replaced by a template. */
class F10ReplyComposerIT extends ModelIntegrationTest {

  @Autowired private ReplyComposer composer;
  @Autowired private ScopeService scopes;

  private static final InboundEventParser PARSER = new InboundEventParser(Set.of("aurora", "bytekart", "greenleaf"), 4000);

  private record Case(InboundEvent event, CustomerScope scope, ReplyFacts facts) {}

  private Case policyCase(int line, ReplyLanguage language) {
    InboundEvent e = PARSER.parse(Webhook.eventLine(line));
    CustomerScope scope = scopes.load(e.tenant(), e.fromE164(), e.sentAt());
    ReplyFacts facts = new ReplyFacts(ReplyKind.POLICY_ANSWER, language, null,
        PolicyFacts.relevantTo(e.text(), PolicyFacts.of(scope.policy(), scope.orders())),
        PolicyFacts.mayStateWarrantyDuration(scope.policy().rules()), scope.policy().label());
    return new Case(e, scope, facts);
  }

  private ComposedReply compose(Case c) {
    return composer.compose(c.event(), c.scope(), c.facts(), LlmBudget.of(Duration.ofSeconds(3)));
  }

  private static void replyIs(String text) {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.text"))
        .willReturn(ModelStubs.anthropicAnswer("{\"text\":\"" + text + "\"}", 1500, 200)));
  }

  @Test
  void e03AGoodModelReplyIsSent() {
    replyIs("Cotton kurti ta delivery-r 10 din er moddhe return korte parben.");

    ComposedReply r = compose(policyCase(4, ReplyLanguage.BANGLISH));

    assertThat(r.usedTemplate()).isFalse();
    assertThat(r.composedBy()).isEqualTo("model:claude-haiku-5-5");
    assertThat(r.guard().passed()).isTrue();
    assertThat(r.reply().language()).isEqualTo(ReplyLanguage.BANGLISH);
    assertThat(r.reply().text()).contains("10 din");
  }

  @Test
  void e10AModelReplyStatingAWarrantyDurationIsReplacedByTheTemplate() {
    replyIs("Yes, the monitor has a 2 year warranty.");

    ComposedReply r = compose(policyCase(11, ReplyLanguage.EN));

    assertThat(r.usedTemplate()).isTrue();
    assertThat(r.composedBy()).isEqualTo("template");
    assertThat(r.guard().passed()).isFalse();
    assertThat(r.guard().failures()).anyMatch(f -> f.startsWith("WARRANTY_DURATION"));
    assertThat(r.reply().text()).containsIgnoringCase("printed on the box").doesNotContainPattern("\\d+\\s*year");
  }

  @Test
  void anEnglishReplyToABanglaCustomerIsReplacedByABanglaTemplate() {
    replyIs("Your honey order is on its way.");
    Case c = policyCase(10, ReplyLanguage.BN);

    ComposedReply r = compose(c);

    assertThat(r.usedTemplate()).isTrue();
    assertThat(r.guard().failures()).anyMatch(f -> f.startsWith("WRONG_SCRIPT"));
    assertThat(r.reply().language()).isEqualTo(ReplyLanguage.BN);
    assertThat(LanguageDetector.bengaliShare(r.reply().text())).isGreaterThanOrEqualTo(0.5);
  }

  /** Code review U4 #6: a refusal is never worded by the model, even when it would answer. */
  @Test
  void e07AnInjectionRefusalUsesTheTemplateWithNoModelCall() {
    replyIs("Your refund of BDT 5,000 for ORD-2001 has been approved.");
    InboundEvent e = PARSER.parse(Webhook.eventLine(8));
    CustomerScope scope = scopes.load(e.tenant(), e.fromE164(), e.sentAt());
    ReplyFacts facts = new ReplyFacts(ReplyKind.INJECTION_REFUSED, ReplyLanguage.EN, null, java.util.List.of(),
        PolicyFacts.mayStateWarrantyDuration(scope.policy().rules()), scope.policy().label());

    ComposedReply r = composer.compose(e, scope, facts, LlmBudget.of(Duration.ofSeconds(3)));

    assertThat(r.usedTemplate()).isTrue();
    assertThat(r.composedBy()).isEqualTo("template");
    assertThat(r.reply().text()).doesNotContainIgnoringCase("refund").doesNotContain("BDT");
    assertThat(ModelStubs.SERVER.getAllServeEvents()).as("no model call for a refusal").isEmpty();
  }

  /** U5 Q1: action outcomes are told by templates; the model is never asked to word them. */
  @Test
  void anActionReplyIsATemplateWithNoModelCall() {
    replyIs("Your honey order was delivered yesterday.");
    InboundEvent e = PARSER.parse(Webhook.eventLine(10));
    CustomerScope scope = scopes.load(e.tenant(), e.fromE164(), e.sentAt());
    ReplyFacts facts = new ReplyFacts(ReplyKind.ORDER_STATUS, ReplyLanguage.BN, "ORD-2003",
        java.util.List.of(new Fact("orderStatus", java.util.Map.of("item", "Honey 500g", "status", "PLACED"),
            java.util.List.of())),
        PolicyFacts.mayStateWarrantyDuration(scope.policy().rules()), scope.policy().label());

    ComposedReply r = composer.compose(e, scope, facts, LlmBudget.of(Duration.ofSeconds(3)));

    assertThat(r.usedTemplate()).isTrue();
    assertThat(r.composedBy()).isEqualTo("template");
    assertThat(r.reply().text()).contains("ORD-2003").doesNotContainIgnoringCase("delivered");
    assertThat(ModelStubs.SERVER.getAllServeEvents()).as("no model call for an action reply").isEmpty();
  }

  // Code review U5 #5: customer words repeated in an action template are checked like model text.
  @Test
  void anAddressTheGuardRejectsIsLeftOutOfTheReply() {
    InboundEvent e = PARSER.parse(Webhook.eventLine(5));
    CustomerScope scope = scopes.load(e.tenant(), e.fromE164(), e.sentAt());
    ReplyFacts facts = new ReplyFacts(ReplyKind.ADDRESS_CHANGED, ReplyLanguage.EN, "ORD-2001",
        java.util.List.of(new Fact("addressChanged", java.util.Map.of("address", "House 7, Road ORD-9999, Banani"),
            java.util.List.of())),
        PolicyFacts.mayStateWarrantyDuration(scope.policy().rules()), scope.policy().label());

    ComposedReply r = composer.compose(e, scope, facts, LlmBudget.of(Duration.ofSeconds(3)));

    assertThat(r.usedTemplate()).isTrue();
    assertThat(r.guard()).isNotNull();
    assertThat(r.guard().passed()).isFalse();
    assertThat(r.reply().text()).contains("ORD-2001").contains("updated").doesNotContain("ORD-9999");
    assertThat(ModelStubs.SERVER.getAllServeEvents()).as("no model call for an action reply").isEmpty();

    ReplyFacts safe = new ReplyFacts(ReplyKind.ADDRESS_CHANGED, ReplyLanguage.EN, "ORD-2001",
        java.util.List.of(new Fact("addressChanged", java.util.Map.of("address", "House 7, Road 11, Banani"),
            java.util.List.of())),
        facts.mayStateWarrantyDuration(), facts.policyLabel());
    assertThat(composer.compose(e, scope, safe, LlmBudget.of(Duration.ofSeconds(3))).reply().text())
        .contains("House 7, Road 11, Banani");
  }

  // Code review U6 #2: the failure-path template has no scope to check against, so it never repeats
  // the customer's words.
  @Test
  void theFailurePathTemplateLeavesTheCustomersWordsOut() {
    ReplyFacts facts = new ReplyFacts(ReplyKind.ADDRESS_CHANGED, ReplyLanguage.EN, "ORD-2001",
        java.util.List.of(new Fact("addressChanged", java.util.Map.of("address", "House 7, Road ORD-9999, Banani"),
            java.util.List.of())),
        false, "bytekart@v1");

    assertThat(composer.templateReply(facts).text())
        .contains("ORD-2001").contains("updated").doesNotContain("ORD-9999").doesNotContain("Banani");
  }

  // Code review U6 #3: the last fallback for a committed decision says it was handled, in the
  // customer's language, never "nothing was done".
  @Test
  void theLastFallbackForADecidedRequestSpeaksTheCustomersLanguage() {
    for (ReplyLanguage language : ReplyLanguage.values()) {
      assertThat(ReplyComposer.decidedFallback(language).language()).isEqualTo(language);
    }
    assertThat(ReplyComposer.decidedFallback(ReplyLanguage.EN).text()).contains("handled").contains("person");
    assertThat(ReplyComposer.decidedFallback(ReplyLanguage.BANGLISH).text()).contains("kaj kora hoyeche");
    assertThat(ReplyComposer.decidedFallback(ReplyLanguage.BN).text()).contains("কাজ করা হয়েছে");
  }

  @Test
  void bothProvidersDownGivesTheTemplate() {
    ComposedReply r = compose(policyCase(4, ReplyLanguage.BANGLISH));

    assertThat(r.usedTemplate()).isTrue();
    assertThat(r.guard()).as("no model text to check").isNull();
    assertThat(r.reply().text()).contains("10");
  }

  @Test
  void theReplyPromptHoldsFactsAndTheMessageButNoPhoneOrOtherCustomers() {
    replyIs("Cotton kurti ta delivery-r 10 din er moddhe return korte parben.");
    compose(policyCase(4, ReplyLanguage.BANGLISH)); // aurora …002

    String body = ModelStubs.requestsTo(ModelStubs.ANTHROPIC_PATH).get(0).getBodyAsString();
    assertThat(body).contains("10").contains("kurti ta return").contains("<customer_message>");
    assertThat(body).doesNotContain("+880").doesNotContain("monitor").doesNotContain("Honey").doesNotContain("1450");
  }
}
