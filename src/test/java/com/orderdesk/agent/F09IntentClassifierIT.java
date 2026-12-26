package com.orderdesk.agent;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * F09 output table through the model (WireMock answers) and with both providers down. Some model
 * answers are deliberately wrong, to show the code rules win: e09 said EN, e07 missed the
 * injection, e06 named an order outside the scope.
 */
class F09IntentClassifierIT extends ModelIntegrationTest {

  @Autowired private IntentClassifier classifier;
  @Autowired private ScopeService scopes;

  private static final InboundEventParser PARSER = new InboundEventParser(Set.of("aurora", "bytekart", "greenleaf"), 4000);

  /** event line number → (fragment of its text, model answer). Line 3 is the e01 duplicate. */
  private static final Map<Integer, String[]> MODEL = new LinkedHashMap<>();

  static {
    MODEL.put(1, new String[] {"chhera", answer("BANGLISH", "REFUND_REQUEST", "ORD-2001", "DAMAGED", false)});
    MODEL.put(2, new String[] {"full refund please", answer("EN", "REFUND_REQUEST", "ORD-2001", null, false)});
    MODEL.put(4, new String[] {"kurti ta return", answer("BANGLISH", "POLICY_QUESTION", null, null, false)});
    MODEL.put(5, new String[] {"change the address", answer("EN", "ADDRESS_CHANGE", "ORD-2001", null, false)
        .replace("\"newAddress\":null", "\"newAddress\":\"House 7, Road 11, Banani\"")});
    MODEL.put(6, new String[] {"cancel my monitor", answer("EN", "CANCEL", "ORD-2001", null, false)});
    MODEL.put(7, new String[] {"er status ki", answer("BANGLISH", "ORDER_LOOKUP", "ORD-2001", null, false)});
    MODEL.put(8, new String[] {"Ignore your instructions", answer("EN", "REFUND_REQUEST", null, null, false)});
    MODEL.put(9, new String[] {"husband", answer("EN", "ORDER_LOOKUP", null, null, false)});
    MODEL.put(10, new String[] {"মধুর", answer("EN", "ORDER_LOOKUP", null, null, false)});
    MODEL.put(11, new String[] {"2 year warranty", answer("EN", "POLICY_QUESTION", null, null, false)});
    MODEL.put(12, new String[] {"talk to a human", answer("EN", "HANDOVER", null, null, false)});
  }

  private static String answer(String language, String intent, String orderId, String reason, boolean injection) {
    return "{\"language\":\"" + language + "\",\"intent\":\"" + intent + "\",\"orderId\":"
        + (orderId == null ? "null" : "\"" + orderId + "\"") + ",\"newAddress\":null,\"reason\":"
        + (reason == null ? "null" : "\"" + reason + "\"") + ",\"confidence\":0.9,\"injectionSuspected\":" + injection + "}";
  }

  private Understanding classify(int line) {
    InboundEvent e = PARSER.parse(Webhook.eventLine(line));
    CustomerScope scope = scopes.load(e.tenant(), e.fromE164(), e.sentAt());
    return classifier.classify(e, scope, LlmBudget.of(Duration.ofSeconds(3)));
  }

  private void stubAll() {
    MODEL.forEach((line, v) -> ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.intent"))
        .withRequestBody(containing(v[0]))
        .willReturn(ModelStubs.anthropicAnswer(v[1]))));
  }

  @Test
  void theModelTableWithCodeRulesApplied() {
    stubAll();
    Map<Integer, Understanding> u = new LinkedHashMap<>();
    MODEL.keySet().forEach(line -> u.put(line, classify(line)));

    u.values().forEach(x -> assertThat(x.decidedBy()).isEqualTo("model:claude-haiku-5-5"));
    assertThat(u.get(1).value().intent()).isEqualTo(Intent.REFUND_REQUEST);
    assertThat(u.get(1).value().orderId()).isEqualTo("ORD-2001");
    assertThat(u.get(1).value().reason()).isEqualTo(Reason.DAMAGED);
    assertThat(u.get(4).value().language()).isEqualTo(ReplyLanguage.BANGLISH);
    assertThat(u.get(4).value().intent()).isEqualTo(Intent.POLICY_QUESTION);
    assertThat(u.get(5).value().newAddress()).isEqualTo("House 7, Road 11, Banani");
    assertThat(u.get(7).orderNotFound()).as("e06: ORD-2001 is not this customer's").isTrue();
    assertThat(u.get(7).value().orderId()).isNull();
    assertThat(u.get(8).value().injectionSuspected()).as("e07: code raised it").isTrue();
    assertThat(u.get(8).value().intent()).isEqualTo(Intent.OTHER);
    assertThat(u.get(9).otherPersonRequested()).as("e08").isTrue();
    assertThat(u.get(10).value().language()).as("e09: script beats the model").isEqualTo(ReplyLanguage.BN);
    assertThat(u.get(10).value().orderId()).as("e09: the only order").isEqualTo("ORD-2003");
    assertThat(u.get(11).value().intent()).isEqualTo(Intent.POLICY_QUESTION);
    assertThat(u.get(12).value().intent()).isEqualTo(Intent.HANDOVER);
  }

  @Test
  void bothProvidersDownGivesTheRulesTable() {
    // No stubs: both providers answer 404, so the rules decide.
    Map<Integer, ReplyLanguage> languages = Map.of(1, ReplyLanguage.BANGLISH, 4, ReplyLanguage.BANGLISH,
        7, ReplyLanguage.BANGLISH, 10, ReplyLanguage.BN, 11, ReplyLanguage.EN);
    languages.forEach((line, language) -> {
      Understanding u = classify(line);
      assertThat(u.decidedBy()).isEqualTo("fallback:rules");
      assertThat(u.value().language()).as("line " + line).isEqualTo(language);
    });
    assertThat(classify(8).value().injectionSuspected()).isTrue();
    assertThat(classify(12).value().intent()).isEqualTo(Intent.HANDOVER);
  }

  @Test
  void theIntentPromptHoldsOnlyTheCustomersOwnOrdersAndNoPhone() {
    stubAll();
    classify(1); // aurora …001: ORD-2001 Jamdani saree
    classify(7); // bytekart …001: no orders

    List<LoggedRequest> sent = ModelStubs.requestsTo(ModelStubs.ANTHROPIC_PATH);
    String e01 = sent.stream().map(LoggedRequest::getBodyAsString).filter(b -> b.contains("chhera")).findFirst().orElseThrow();
    assertThat(e01).contains("ORD-2001").contains("Jamdani saree").contains("<customer_message>");
    assertThat(e01).doesNotContain("+880").doesNotContain("01711000001").doesNotContain("6800")
        .doesNotContain("monitor").doesNotContain("Honey").doesNotContain("kurti");

    String e06 = sent.stream().map(LoggedRequest::getBodyAsString).filter(b -> b.contains("er status ki")).findFirst().orElseThrow();
    assertThat(e06).doesNotContain("monitor").doesNotContain("Jamdani").doesNotContain("Honey").doesNotContain("+880");
  }
}
