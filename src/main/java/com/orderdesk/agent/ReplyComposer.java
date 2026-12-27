package com.orderdesk.agent;

import com.orderdesk.inbox.InboundEvent;
import com.orderdesk.inbox.Reply;
import com.orderdesk.inbox.ReplyLanguage;
import com.orderdesk.llm.LlmBudget;
import com.orderdesk.llm.LlmGateway;
import com.orderdesk.llm.LlmPurpose;
import com.orderdesk.llm.LlmRequest;
import com.orderdesk.llm.LlmResult;
import com.orderdesk.scope.CustomerScope;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * F10: the model writes the wording of a reply whose content code already decided; {@link
 * ReplyGuard} checks it, and the template replaces it when it fails or no provider answers
 * (U4-I3). Template-only kinds ({@link ReplyKind#templateOnly()}: refusals and action outcomes) always use the template, with no model call. Runs outside any transaction or conversation turn (U4-I6).
 */
@Service
public class ReplyComposer {

  public static final String TEMPLATE = "template";

  private final LlmGateway gateway;
  private final ReplyGuard guard;
  private final ReplyTemplates templates;
  private final AgentProperties properties;
  private final String systemPrompt = Prompts.load("reply.txt");

  public ReplyComposer(
      LlmGateway gateway, ReplyGuard guard, ReplyTemplates templates, AgentProperties properties) {
    this.gateway = gateway;
    this.guard = guard;
    this.templates = templates;
    this.properties = properties;
  }

  public ComposedReply compose(InboundEvent event, CustomerScope scope, ReplyFacts facts, LlmBudget budget) {
    String template = templates.render(facts);
    if (facts.kind().templateOnly() && carriesCustomerText(facts)) {
      // The template repeats the customer's own words: check them like model text (code review U5 #5).
      // An action template states what code did, so an ACTION_CLAIM is expected here.
      GuardResult checked = guard.check(template, facts, scope);
      List<String> failures =
          checked.failures().stream().filter(f -> !f.startsWith("ACTION_CLAIM")).toList();
      if (!failures.isEmpty()) {
        ReplyFacts withheld = new ReplyFacts(facts.kind(), facts.language(), facts.orderId(), List.of(),
            facts.mayStateWarrantyDuration(), facts.policyLabel());
        return new ComposedReply(new Reply(facts.language(), templates.render(withheld)), TEMPLATE,
            new GuardResult(false, failures), true);
      }
    }
    Optional<LlmResult> answer = Optional.empty();
    if (gateway.anyConfigured() && !facts.kind().templateOnly()) {
      answer =
          gateway.complete(
              new LlmRequest(
                  LlmPurpose.REPLY,
                  event.tenant(),
                  event.eventId(),
                  systemPrompt,
                  user(event, scope, facts, template),
                  AgentSchemas.reply(),
                  properties.maxTokensReply(),
                  budget));
    }
    if (answer.isEmpty()) {
      return new ComposedReply(new Reply(facts.language(), template), TEMPLATE, null, true);
    }
    String text = answer.get().output().path("text").asText().strip();
    GuardResult result = guard.check(text, facts, scope);
    if (!result.passed()) {
      return new ComposedReply(new Reply(facts.language(), template), TEMPLATE, result, true);
    }
    return new ComposedReply(new Reply(facts.language(), text), "model:" + answer.get().model(), result, false);
  }

  private static boolean carriesCustomerText(ReplyFacts facts) {
    return facts.facts().stream().anyMatch(f -> f.params().containsKey("address"));
  }

  /**
   * The fixed template for already decided facts, with no model call. Used when composing failed
   * after the decision was committed, so the customer still hears what was done. There is no scope
   * here to check the customer's own words against, so they are left out (code review U6 #2).
   */
  public Reply templateReply(ReplyFacts facts) {
    ReplyFacts safe = carriesCustomerText(facts)
        ? new ReplyFacts(facts.kind(), facts.language(), facts.orderId(), List.of(),
            facts.mayStateWarrantyDuration(), facts.policyLabel())
        : facts;
    return new Reply(facts.language(), templates.render(safe));
  }

  /**
   * U7 / F19: the reply when nothing could be decided (time budget, error): template
   * {@code SAFE_FAILURE} in the customer's language. Falls back to fixed English text if even the
   * template fails, so it cannot fail.
   */
  public Reply safeFailure(ReplyLanguage language) {
    ReplyLanguage lang = language == null ? ReplyLanguage.EN : language;
    try {
      return new Reply(lang, templates.render(
          new ReplyFacts(ReplyKind.SAFE_FAILURE, lang, null, List.of(), false, null)));
    } catch (RuntimeException templateError) {
      return new Reply(ReplyLanguage.EN, "We got your message. A person will reply here soon.");
    }
  }

  /**
   * Last resort when even the template failed for a committed decision: fixed text in the
   * customer's language that says the request was handled, never that nothing happened (code
   * review U6 #3). No templates, no parameters, so it cannot fail.
   */
  public static Reply decidedFallback(ReplyLanguage language) {
    ReplyLanguage lang = language == null ? ReplyLanguage.EN : language;
    String text = switch (lang) {
      case BN -> "আপনার অনুরোধটি নিয়ে কাজ করা হয়েছে। একজন মানুষ এখানে বিস্তারিত নিশ্চিত করবেন।";
      case BANGLISH -> "Apnar request ta niye kaj kora hoyeche. Ekjon manush ekhane details confirm korben.";
      default -> "Your request has been handled. A person will confirm the details here.";
    };
    return new Reply(lang, text);
  }

  private static String user(InboundEvent event, CustomerScope scope, ReplyFacts facts, String template) {
    StringBuilder out = new StringBuilder();
    out.append("Reply kind: ").append(facts.kind().name()).append('\n');
    out.append("Reply language: ").append(facts.language().name()).append('\n');
    if (facts.orderId() != null) {
      out.append("Order the reply is about: ").append(facts.orderId()).append('\n');
    }
    out.append("Warranty duration may be stated: ").append(facts.mayStateWarrantyDuration()).append('\n');
    out.append("\nFacts you may use (state nothing else):\n");
    if (facts.facts().isEmpty()) {
      out.append("(none)\n");
    }
    facts.facts().forEach(f -> out.append("- ").append(f.key()).append(": ").append(params(f.params())).append('\n'));
    out.append("\nA correct reply you may reword:\n").append(template).append('\n');
    out.append("\nThe customer's own orders:\n").append(Prompts.orders(scope)).append('\n');
    if (scope.policy() != null) {
      out.append("\nPolicy in force (").append(scope.policy().label()).append("):\n")
          .append(scope.policy().text()).append('\n');
    }
    out.append('\n').append(Prompts.customerMessage(event.text()));
    return out.toString();
  }

  private static String params(Map<String, String> params) {
    return params.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .map(e -> e.getKey() + "=" + e.getValue())
        .collect(Collectors.joining(", "));
  }
}
