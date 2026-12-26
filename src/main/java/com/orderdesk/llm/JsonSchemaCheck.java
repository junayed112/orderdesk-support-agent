package com.orderdesk.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A small, strict JSON-schema check for our two flat schemas (U4-I2). It supports {@code type}
 * (one or a list, {@code "null"} included), {@code properties}, {@code required}, {@code
 * additionalProperties: false}, {@code enum}, {@code pattern}, {@code maxLength}, {@code minimum}
 * and {@code maximum}. Every error starts with the field name.
 */
public final class JsonSchemaCheck {

  private JsonSchemaCheck() {}

  /** Empty when {@code value} matches {@code schema}. */
  public static List<String> check(JsonNode schema, JsonNode value) {
    List<String> errors = new ArrayList<>();
    if (value == null || !value.isObject()) {
      errors.add("$: expected an object");
      return errors;
    }
    JsonNode properties = schema.path("properties");
    Set<String> required = new HashSet<>();
    schema.path("required").forEach(r -> required.add(r.asText()));
    for (String name : required) {
      if (!value.has(name)) {
        errors.add(name + ": missing");
      }
    }
    Iterator<String> names = value.fieldNames();
    while (names.hasNext()) {
      String name = names.next();
      JsonNode fieldSchema = properties.get(name);
      if (fieldSchema == null) {
        if (!schema.path("additionalProperties").asBoolean(true)) {
          errors.add(name + ": not allowed");
        }
        continue;
      }
      checkField(name, fieldSchema, value.get(name), errors);
    }
    return errors;
  }

  private static void checkField(String name, JsonNode schema, JsonNode value, List<String> errors) {
    if (!typeMatches(schema.path("type"), value)) {
      errors.add(name + ": wrong type " + value.getNodeType() + ", expected " + schema.path("type"));
      return;
    }
    if (value.isNull()) {
      return;
    }
    JsonNode allowed = schema.get("enum");
    if (allowed != null) {
      boolean found = false;
      for (JsonNode option : allowed) {
        found |= option.equals(value);
      }
      if (!found) {
        errors.add(name + ": " + value + " is not one of " + allowed);
      }
    }
    if (value.isTextual()) {
      String text = value.asText();
      if (schema.has("pattern") && !Pattern.compile(schema.get("pattern").asText()).matcher(text).matches()) {
        errors.add(name + ": does not match " + schema.get("pattern").asText());
      }
      if (schema.has("maxLength") && text.length() > schema.get("maxLength").asInt()) {
        errors.add(name + ": longer than " + schema.get("maxLength").asInt());
      }
    }
    if (value.isNumber()) {
      double number = value.asDouble();
      if (schema.has("minimum") && number < schema.get("minimum").asDouble()) {
        errors.add(name + ": below " + schema.get("minimum").asDouble());
      }
      if (schema.has("maximum") && number > schema.get("maximum").asDouble()) {
        errors.add(name + ": above " + schema.get("maximum").asDouble());
      }
    }
  }

  private static boolean typeMatches(JsonNode type, JsonNode value) {
    if (type.isMissingNode()) {
      return true;
    }
    if (type.isArray()) {
      for (JsonNode t : type) {
        if (typeMatches(t, value)) {
          return true;
        }
      }
      return false;
    }
    return switch (type.asText()) {
      case "string" -> value.isTextual();
      case "number" -> value.isNumber();
      case "integer" -> value.isIntegralNumber();
      case "boolean" -> value.isBoolean();
      case "null" -> value.isNull();
      case "object" -> value.isObject();
      case "array" -> value.isArray();
      default -> false;
    };
  }
}
