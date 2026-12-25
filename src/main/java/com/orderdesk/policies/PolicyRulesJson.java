package com.orderdesk.policies;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.orderdesk.orders.OrderStatus;
import java.util.ArrayList;
import java.util.List;

/**
 * Strict JSON binding for {@link PolicyRules}: unknown fields, wrong types (no "7" for 7), unknown
 * statuses, negative numbers and {@code from} after {@code to} are all refused.
 */
public final class PolicyRulesJson {

  /** Strict mapper shared by policy parsing; also writes rules without null fields. */
  static final ObjectMapper STRICT =
      JsonMapper.builder()
          .addModule(new JavaTimeModule())
          .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
          .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
          .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT) // 7.5 must not become 7
          .withCoercionConfig( // 123 or true must not become the text "123" / "true"
              LogicalType.Textual,
              c ->
                  c.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                      .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                      .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
          .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
          .build();

  private PolicyRulesJson() {}

  public static PolicyRules parse(String json) {
    try {
      return parse(STRICT.readTree(json));
    } catch (JsonProcessingException e) {
      throw new InvalidPolicyRulesException(
          List.of("rules are not valid JSON: " + e.getOriginalMessage()));
    }
  }

  public static PolicyRules parse(JsonNode node) {
    if (node == null || !node.isObject()) {
      throw new InvalidPolicyRulesException(List.of("rules must be a JSON object"));
    }
    PolicyRules rules;
    try {
      rules = STRICT.treeToValue(node, PolicyRules.class);
    } catch (JsonProcessingException | IllegalArgumentException e) {
      String message =
          e instanceof JsonProcessingException j ? j.getOriginalMessage() : e.getMessage();
      throw new InvalidPolicyRulesException(List.of(message));
    }
    List<String> errors = validate(rules);
    if (!errors.isEmpty()) {
      throw new InvalidPolicyRulesException(errors);
    }
    return rules;
  }

  public static String write(PolicyRules rules) {
    try {
      return STRICT.writeValueAsString(rules);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  private static List<String> validate(PolicyRules r) {
    List<String> errors = new ArrayList<>();
    statuses("cancelAllowedStatuses", r.cancelAllowedStatuses(), errors);
    statuses("addressChangeAllowedStatuses", r.addressChangeAllowedStatuses(), errors);
    notNegative("returnWindowDays", r.returnWindowDays(), errors);
    notNegative("saleItemReturnWindowDays", r.saleItemReturnWindowDays(), errors);
    if (r.saleItems() != null) {
      for (int i = 0; i < r.saleItems().size(); i++) {
        SaleItem s = r.saleItems().get(i);
        if (s == null || s.item() == null || s.item().isBlank()) {
          errors.add("saleItems[" + i + "].item is required");
        } else if (s.from() != null && s.to() != null && s.from().isAfter(s.to())) {
          errors.add("saleItems[" + i + "]: from " + s.from() + " is after to " + s.to());
        }
      }
    }
    if (r.damagedRefund() != null) {
      if (r.damagedRefund().allowed() == null) {
        errors.add("damagedRefund.allowed is required");
      }
      notNegative("damagedRefund.reportWithinHours", r.damagedRefund().reportWithinHours(), errors);
    }
    return errors;
  }

  private static void statuses(String field, List<OrderStatus> values, List<String> errors) {
    if (values != null && values.stream().anyMatch(s -> s == null || s == OrderStatus.UNKNOWN)) {
      errors.add(field + " may only contain PLACED, PACKED, SHIPPED, DELIVERED, CANCELLED");
    }
  }

  private static void notNegative(String field, Integer value, List<String> errors) {
    if (value != null && value < 0) {
      errors.add(field + " must not be negative");
    }
  }
}
