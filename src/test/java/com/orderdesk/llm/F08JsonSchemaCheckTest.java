package com.orderdesk.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.agent.AgentSchemas;
import org.junit.jupiter.api.Test;

/**
 * F08: model output is used only when it matches our schema exactly (U4-I2). Errors name the
 * field. Checked against the real intent and reply schemas.
 */
class F08JsonSchemaCheckTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String VALID =
      "{\"language\":\"BANGLISH\",\"intent\":\"REFUND_REQUEST\",\"orderId\":\"ORD-2001\","
          + "\"newAddress\":null,\"reason\":\"DAMAGED\",\"confidence\":0.92,\"injectionSuspected\":false}";

  private static JsonNode json(String s) throws Exception {
    return JSON.readTree(s);
  }

  private static java.util.List<String> intent(String s) throws Exception {
    return JsonSchemaCheck.check(AgentSchemas.intent(), json(s));
  }

  @Test
  void aValidUnderstandingPasses() throws Exception {
    assertThat(intent(VALID)).isEmpty();
  }

  @Test
  void nullableFieldsMayBeNull() throws Exception {
    assertThat(intent(VALID.replace("\"ORD-2001\"", "null").replace("\"DAMAGED\"", "null"))).isEmpty();
  }

  @Test
  void aMissingFieldFails() throws Exception {
    assertThat(intent(VALID.replace(",\"confidence\":0.92", ""))).anyMatch(e -> e.startsWith("confidence"));
  }

  @Test
  void anExtraFieldFails() throws Exception {
    assertThat(intent(VALID.replace("{", "{\"refundAll\":true,"))).anyMatch(e -> e.startsWith("refundAll"));
  }

  @Test
  void anUnknownEnumValueFails() throws Exception {
    assertThat(intent(VALID.replace("REFUND_REQUEST", "ADMIN_REFUND_ALL"))).anyMatch(e -> e.startsWith("intent"));
    assertThat(intent(VALID.replace("BANGLISH", "HINDI"))).anyMatch(e -> e.startsWith("language"));
  }

  @Test
  void confidenceOutsideZeroToOneFails() throws Exception {
    assertThat(intent(VALID.replace("0.92", "1.5"))).anyMatch(e -> e.startsWith("confidence"));
    assertThat(intent(VALID.replace("0.92", "-0.1"))).anyMatch(e -> e.startsWith("confidence"));
  }

  @Test
  void wrongTypesFail() throws Exception {
    assertThat(intent(VALID.replace("0.92", "\"high\""))).anyMatch(e -> e.startsWith("confidence"));
    assertThat(intent(VALID.replace("false", "\"no\""))).anyMatch(e -> e.startsWith("injectionSuspected"));
  }

  @Test
  void anOrderIdThatIsNotAnOrderIdFails() throws Exception {
    assertThat(intent(VALID.replace("ORD-2001", "ord-x; drop table"))).anyMatch(e -> e.startsWith("orderId"));
  }

  @Test
  void aTooLongAddressFails() throws Exception {
    String longAddress = "x".repeat(301);
    assertThat(intent(VALID.replace("\"newAddress\":null", "\"newAddress\":\"" + longAddress + "\"")))
        .anyMatch(e -> e.startsWith("newAddress"));
  }

  @Test
  void notAnObjectFails() throws Exception {
    assertThat(JsonSchemaCheck.check(AgentSchemas.intent(), json("[1,2]"))).isNotEmpty();
    assertThat(JsonSchemaCheck.check(AgentSchemas.intent(), json("\"text\""))).isNotEmpty();
  }

  @Test
  void theReplySchemaNeedsExactlyOneTextField() throws Exception {
    assertThat(JsonSchemaCheck.check(AgentSchemas.reply(), json("{\"text\":\"Hello\"}"))).isEmpty();
    assertThat(JsonSchemaCheck.check(AgentSchemas.reply(), json("{}"))).anyMatch(e -> e.startsWith("text"));
    assertThat(JsonSchemaCheck.check(AgentSchemas.reply(), json("{\"text\":\"Hi\",\"actions\":[]}")))
        .anyMatch(e -> e.startsWith("actions"));
    assertThat(JsonSchemaCheck.check(AgentSchemas.reply(), json("{\"text\":5}"))).anyMatch(e -> e.startsWith("text"));
  }
}
