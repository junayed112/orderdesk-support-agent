package com.orderdesk.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * One WireMock server for both model providers, shared by every test JVM-wide (so Spring contexts
 * with the same model settings are cached and reused). The primary is the Anthropic Messages API
 * at {@code /v1/messages}; the secondary is an OpenAI-compatible endpoint at {@code
 * /openai/chat/completions} (Gemini's OpenAI-compatible API in production). Never a real model.
 */
public final class ModelStubs {

  public static final String ANTHROPIC_KEY = "test-anthropic-key";
  public static final String SECONDARY_KEY = "test-secondary-key";
  public static final String PRIMARY_MODEL = "claude-haiku-5-5";
  public static final String SECONDARY_MODEL = "gemini-test-flash";
  public static final String ANTHROPIC_PATH = "/v1/messages";
  public static final String SECONDARY_PATH = "/openai/chat/completions";

  public static final WireMockServer SERVER = new WireMockServer(options().dynamicPort());
  private static final ObjectMapper JSON = new ObjectMapper();

  static {
    SERVER.start();
  }

  private ModelStubs() {}

  /** Both providers configured, pointing at {@link #SERVER}. Short timeouts for tests. */
  public static void bothProviders(DynamicPropertyRegistry registry) {
    primaryOnly(registry);
    registry.add("orderdesk.llm.secondary.api-key", () -> SECONDARY_KEY);
    registry.add("orderdesk.llm.secondary.base-url", () -> SERVER.baseUrl() + "/openai/");
    registry.add("orderdesk.llm.secondary.model", () -> SECONDARY_MODEL);
    registry.add("orderdesk.llm.secondary.input-usd-per-mtok", () -> "0");
    registry.add("orderdesk.llm.secondary.output-usd-per-mtok", () -> "0");
  }

  /** Only the primary configured; the secondary has no key and is skipped. */
  public static void primaryOnly(DynamicPropertyRegistry registry) {
    registry.add("orderdesk.llm.primary.api-key", () -> ANTHROPIC_KEY);
    registry.add("orderdesk.llm.primary.base-url", SERVER::baseUrl);
    registry.add("orderdesk.llm.call-timeout", () -> "1s");
    registry.add("orderdesk.llm.message-budget", () -> "3s");
  }

  public static MappingBuilder anthropic() {
    return post(urlPathEqualTo(ANTHROPIC_PATH));
  }

  public static MappingBuilder secondary() {
    return post(urlPathEqualTo(SECONDARY_PATH));
  }

  /** A Messages API answer whose only text block is {@code text} (the model's JSON as a string). */
  public static ResponseDefinitionBuilder anthropicAnswer(String text, int inputTokens, int outputTokens) {
    ObjectNode body = JSON.createObjectNode();
    body.put("id", "msg_test");
    body.put("type", "message");
    body.put("role", "assistant");
    body.put("model", PRIMARY_MODEL);
    body.putArray("content").addObject().put("type", "text").put("text", text);
    body.put("stop_reason", "end_turn");
    body.putNull("stop_sequence");
    body.putObject("usage").put("input_tokens", inputTokens).put("output_tokens", outputTokens);
    return aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body.toString());
  }

  public static ResponseDefinitionBuilder anthropicAnswer(String text) {
    return anthropicAnswer(text, 1200, 150);
  }

  /** An OpenAI-compatible chat completion whose message content is {@code text}. */
  public static ResponseDefinitionBuilder secondaryAnswer(String text, int promptTokens, int completionTokens) {
    ObjectNode body = JSON.createObjectNode();
    body.put("id", "chatcmpl-test");
    body.put("object", "chat.completion");
    body.put("model", SECONDARY_MODEL);
    ObjectNode choice = body.putArray("choices").addObject();
    choice.put("index", 0);
    choice.putObject("message").put("role", "assistant").put("content", text);
    choice.put("finish_reason", "stop");
    body.putObject("usage").put("prompt_tokens", promptTokens).put("completion_tokens", completionTokens)
        .put("total_tokens", promptTokens + completionTokens);
    return aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body.toString());
  }

  public static ResponseDefinitionBuilder secondaryAnswer(String text) {
    return secondaryAnswer(text, 900, 120);
  }

  public static ResponseDefinitionBuilder status(int status) {
    return aResponse().withStatus(status).withHeader("Content-Type", "application/json")
        .withBody("{\"type\":\"error\",\"error\":{\"type\":\"api_error\",\"message\":\"stub\"}}");
  }

  public static List<LoggedRequest> requestsTo(String path) {
    return SERVER.findAll(com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(urlPathEqualTo(path)));
  }
}
