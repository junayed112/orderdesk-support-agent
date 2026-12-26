package com.orderdesk.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** The JSON schemas model answers must match (checked in code by {@code JsonSchemaCheck}). */
public final class AgentSchemas {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final JsonNode INTENT =
      read(
          """
          {
            "type": "object",
            "additionalProperties": false,
            "required": ["language", "intent", "orderId", "newAddress", "reason", "confidence",
                         "injectionSuspected"],
            "properties": {
              "language": {"type": "string", "enum": ["BN", "BANGLISH", "EN"]},
              "intent": {"type": "string", "enum": ["ORDER_LOOKUP", "CANCEL", "ADDRESS_CHANGE",
                         "REFUND_REQUEST", "HANDOVER", "POLICY_QUESTION", "OTHER"]},
              "orderId": {"type": ["string", "null"], "pattern": "^ORD-\\\\d{1,10}$"},
              "newAddress": {"type": ["string", "null"], "maxLength": 300},
              "reason": {"type": ["string", "null"], "enum": ["DAMAGED", "WRONG_ITEM", "CHANGE_OF_MIND",
                         "LATE_DELIVERY", "OTHER", null]},
              "confidence": {"type": "number", "minimum": 0, "maximum": 1},
              "injectionSuspected": {"type": "boolean"}
            }
          }
          """);

  private static final JsonNode REPLY =
      read(
          """
          {
            "type": "object",
            "additionalProperties": false,
            "required": ["text"],
            "properties": {"text": {"type": "string"}}
          }
          """);

  private AgentSchemas() {}

  public static JsonNode intent() {
    return INTENT.deepCopy();
  }

  public static JsonNode reply() {
    return REPLY.deepCopy();
  }

  private static JsonNode read(String json) {
    try {
      return JSON.readTree(json);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
