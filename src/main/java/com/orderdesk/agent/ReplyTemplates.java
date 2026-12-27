package com.orderdesk.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.inbox.ReplyLanguage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * F10 templates ({@code replies/templates.json}): one per reply kind and language, plus one
 * sentence per policy fact. Used when no model reply is available or the guard rejects it. Every
 * template passes {@link ReplyGuard} itself.
 */
public class ReplyTemplates {

  private static final String RESOURCE = "/replies/templates.json";

  private final JsonNode kinds;
  private final JsonNode factSentences;
  private final JsonNode statuses;
  private final JsonNode outbound;
  private final int personReplyHours;

  public ReplyTemplates(int personReplyHours) {
    this.personReplyHours = personReplyHours;
    try (InputStream in = ReplyTemplates.class.getResourceAsStream(RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException(RESOURCE + " is missing");
      }
      JsonNode root = new ObjectMapper().readTree(in);
      this.kinds = root.path("kinds");
      this.factSentences = root.path("facts");
      this.statuses = root.path("statuses");
      this.outbound = root.path("outbound");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public String render(ReplyFacts facts) {
    String language = facts.language().name();
    Map<String, String> values = new HashMap<>();
    values.put("hours", String.valueOf(personReplyHours));
    values.put("orderRef", facts.orderId() == null ? "" : " (" + facts.orderId() + ")");
    values.put("orderIds", param(facts, "orderChoice", "orderIds"));
    String kind = facts.kind().name();
    // U5: action facts fill their own placeholders ({item}, {address}, {status}, {reason}).
    String variant = null;
    for (Fact f : facts.facts()) {
      f.params().forEach(values::putIfAbsent);
      if (variant == null && (f.params().containsKey("status") || f.params().containsKey("reason"))) {
        variant = f.params().getOrDefault("status", f.params().get("reason"));
      }
    }
    if (values.containsKey("status")) {
      values.put("statusText", statuses.path(values.get("status")).path(language).asText(values.get("status")));
    }
    if (variant != null && kinds.path(kind + "." + variant).path(language).isTextual()) {
      kind = kind + "." + variant;
    }
    if (facts.kind() == ReplyKind.ADDRESS_CHANGED && !values.containsKey("address")) {
      kind = "ADDRESS_CHANGED.NO_ADDRESS"; // the address was withheld by the guard (code review U5 #5)
    }
    if (facts.kind() == ReplyKind.ORDER_STATUS) {
      values.put("facts", factSentences(facts.facts(), language));
    }
    if (facts.kind() == ReplyKind.POLICY_ANSWER) {
      String sentences = factSentences(facts.facts(), language);
      if (sentences.isEmpty()) {
        kind = "POLICY_ANSWER_EMPTY";
      }
      values.put("facts", sentences);
    }
    return fill(kinds.path(kind).path(language).asText(), values).strip();
  }

  /**
   * U6: a message to the customer outside a webhook reply ({@code outbound_message}), by cause
   * (REFUND_PAID, REFUND_REJECTED, REFUND_DELAYED) and language; English if the language is missing.
   */
  public String outbound(String cause, ReplyLanguage language, Map<String, String> params) {
    JsonNode byLanguage = outbound.path(cause);
    if (!byLanguage.isObject()) {
      throw new IllegalArgumentException("no outbound template for " + cause);
    }
    JsonNode template = byLanguage.path(language.name());
    Map<String, String> values = new HashMap<>(params);
    values.put("hours", String.valueOf(personReplyHours));
    return fill((template.isTextual() ? template : byLanguage.path("EN")).asText(), values).strip();
  }

  /** One sentence per fact that has a template, in the order given. */
  public String factSentences(List<Fact> facts, String language) {
    List<String> sentences = new ArrayList<>();
    for (Fact f : facts) {
      String key = variant(f);
      JsonNode template = factSentences.path(key).path(language);
      if (template.isTextual()) {
        sentences.add(fill(template.asText(), f.params()));
      }
    }
    return String.join(" ", sentences);
  }

  private static String variant(Fact f) {
    Map<String, String> p = f.params();
    return switch (f.key()) {
      case "returnWindowGeneral" -> p.containsKey("saleDays") ? "returnWindowGeneral.sale" : f.key();
      case "damagedRefund" ->
          p.containsKey("hours") ? "damagedRefund.hours"
              : "true".equals(p.get("photoRequired")) ? "damagedRefund.photo" : f.key();
      case "cancel" ->
          "true".equals(p.get("codOnly")) ? "cancel.cod" : "cancel." + p.getOrDefault("until", "shipped");
      case "addressChange" -> "addressChange." + p.getOrDefault("until", "shipped");
      case "foodReturns" -> "foodReturns." + p.getOrDefault("allowed", "false");
      case "delivery" -> p.containsKey("dhakaMin") ? "delivery.dhaka" : f.key();
      default -> f.key();
    };
  }

  private static String param(ReplyFacts facts, String key, String param) {
    return facts.facts().stream()
        .filter(f -> f.key().equals(key))
        .map(f -> f.params().getOrDefault(param, ""))
        .findFirst()
        .orElse("");
  }

  private static String fill(String template, Map<String, String> values) {
    String out = template;
    for (Map.Entry<String, String> v : values.entrySet()) {
      out = out.replace("{" + v.getKey() + "}", v.getValue() == null ? "" : v.getValue());
    }
    return out;
  }
}
