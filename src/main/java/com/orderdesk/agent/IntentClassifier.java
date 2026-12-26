package com.orderdesk.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.orderdesk.inbox.InboundEvent;
import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.llm.LlmBudget;
import com.orderdesk.llm.LlmGateway;
import com.orderdesk.llm.LlmPurpose;
import com.orderdesk.llm.LlmRequest;
import com.orderdesk.llm.LlmResult;
import com.orderdesk.llm.RuleBasedFallback;
import com.orderdesk.scope.CustomerScope;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * F09: understands one message. Asks the model (through the gateway) with the customer's scope
 * only; when no provider gives a usable answer, the rules do. Either way the code rules are
 * applied last. Runs outside any transaction or conversation turn (U4-I6).
 */
@Service
public class IntentClassifier {

  public static final String FALLBACK = "fallback:rules";

  private final LlmGateway gateway;
  private final RuleBasedFallback fallback;
  private final UnderstandingRules rules;
  private final AgentProperties properties;
  private final String systemPrompt = Prompts.load("intent.txt");

  public IntentClassifier(
      LlmGateway gateway, RuleBasedFallback fallback, UnderstandingRules rules, AgentProperties properties) {
    this.gateway = gateway;
    this.fallback = fallback;
    this.rules = rules;
    this.properties = properties;
  }

  public Understanding classify(InboundEvent event, CustomerScope scope, LlmBudget budget) {
    Optional<LlmResult> answer = Optional.empty();
    if (gateway.anyConfigured()) {
      answer =
          gateway.complete(
              new LlmRequest(
                  LlmPurpose.INTENT,
                  event.tenant(),
                  event.eventId(),
                  systemPrompt,
                  "The customer's own orders:\n" + Prompts.orders(scope) + "\n\n"
                      + Prompts.customerMessage(event.text()),
                  AgentSchemas.intent(),
                  properties.maxTokensIntent(),
                  budget));
    }
    if (answer.isPresent()) {
      return rules.apply(read(answer.get().output()), "model:" + answer.get().model(), event.text(), scope);
    }
    return rules.apply(fallback.understand(event.text()), FALLBACK, event.text(), scope);
  }

  /** Schema-checked JSON to the record (the schema guarantees every field and value). */
  private static MessageUnderstanding read(JsonNode o) {
    return new MessageUnderstanding(
        ReplyLanguage.valueOf(o.path("language").asText()),
        Intent.valueOf(o.path("intent").asText()),
        o.path("orderId").isTextual() ? o.path("orderId").asText() : null,
        o.path("newAddress").isTextual() ? o.path("newAddress").asText() : null,
        o.path("reason").isTextual() ? Reason.valueOf(o.path("reason").asText()) : null,
        o.path("confidence").asDouble(),
        o.path("injectionSuspected").asBoolean());
  }
}
