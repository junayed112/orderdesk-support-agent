package com.orderdesk.llm;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.orderdesk.agent.AgentSchemas;
import com.orderdesk.support.ModelStubs;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** F08 primary: the Messages API request we send and how answers and failures are read. */
class F08AnthropicClientIT {

  private final ObjectMapper json = new ObjectMapper();
  private AnthropicClient client;

  @BeforeEach
  void setUp() {
    ModelStubs.SERVER.resetAll();
    client = new AnthropicClient(new LlmProperties.Provider(ModelStubs.ANTHROPIC_KEY, ModelStubs.SERVER.baseUrl(),
        ModelStubs.PRIMARY_MODEL, new BigDecimal("0.10"), new BigDecimal("0.50")));
  }

  private static LlmRequest request() {
    return new LlmRequest(LlmPurpose.INTENT, "aurora", "a-1", "SYSTEM PROMPT TEXT",
        "<customer_message>hello</customer_message>", AgentSchemas.intent(), 400, LlmBudget.of(Duration.ofSeconds(5)));
  }

  @Test
  void sendsHaikuWithStructuredOutputNoThinkingAndNoTemperature() throws Exception {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.anthropicAnswer("{\"text\":\"hi\"}", 1234, 56)));

    ProviderReply reply = client.call(request(), Duration.ofSeconds(2));

    assertThat(reply.text()).isEqualTo("{\"text\":\"hi\"}");
    assertThat(reply.inputTokens()).isEqualTo(1234);
    assertThat(reply.outputTokens()).isEqualTo(56);

    ModelStubs.SERVER.verify(1, postRequestedFor(urlPathEqualTo(ModelStubs.ANTHROPIC_PATH))
        .withHeader("anthropic-version", com.github.tomakehurst.wiremock.client.WireMock.matching(".+"))
        .withRequestBody(matchingJsonPath("$.model", equalTo("claude-haiku-5-5")))
        .withRequestBody(matchingJsonPath("$.max_tokens", equalTo("400")))
        .withRequestBody(matchingJsonPath("$.output_config.format.type", equalTo("json_schema")))
        .withRequestBody(matchingJsonPath("$.output_config.format.schema.properties.intent"))
        .withRequestBody(matchingJsonPath("$.thinking.type", equalTo("disabled"))));

    LoggedRequest sent = ModelStubs.requestsTo(ModelStubs.ANTHROPIC_PATH).get(0);
    JsonNode body = json.readTree(sent.getBodyAsString());
    // SDK 3.16 sends the key as "Authorization: Bearer"; older versions used "x-api-key".
    String authorization = sent.getHeader("Authorization");
    String apiKeyHeader = sent.containsHeader("x-api-key") ? sent.getHeader("x-api-key") : null;
    assertThat(("Bearer " + ModelStubs.ANTHROPIC_KEY).equals(authorization) || ModelStubs.ANTHROPIC_KEY.equals(apiKeyHeader))
        .as("the API key is sent").isTrue();
    assertThat(body.has("temperature")).isFalse();
    assertThat(body.toString()).contains("SYSTEM PROMPT TEXT").contains("<customer_message>hello</customer_message>");
    assertThat(body.path("messages").get(0).path("role").asText()).isEqualTo("user");
  }

  @Test
  void aServerErrorIsOneFailedCallWithNoHiddenRetry() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.status(500)));

    LlmCallException e = catchThrowableOfType(LlmCallException.class, () -> client.call(request(), Duration.ofSeconds(2)));

    assertThat(e.failure()).isEqualTo(LlmFailure.HTTP_ERROR);
    ModelStubs.SERVER.verify(1, postRequestedFor(urlPathEqualTo(ModelStubs.ANTHROPIC_PATH)));
  }

  @Test
  void aRateLimitIsRateLimited() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.status(429)));

    LlmCallException e = catchThrowableOfType(LlmCallException.class, () -> client.call(request(), Duration.ofSeconds(2)));

    assertThat(e.failure()).isEqualTo(LlmFailure.RATE_LIMITED);
    ModelStubs.SERVER.verify(1, postRequestedFor(urlPathEqualTo(ModelStubs.ANTHROPIC_PATH)));
  }

  @Test
  void aSlowAnswerIsATimeout() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic()
        .willReturn(ModelStubs.anthropicAnswer("{\"text\":\"late\"}").withFixedDelay(1500)));

    long started = System.nanoTime();
    LlmCallException e =
        catchThrowableOfType(LlmCallException.class, () -> client.call(request(), Duration.ofMillis(400)));
    long tookMs = (System.nanoTime() - started) / 1_000_000;

    assertThat(e.failure()).isEqualTo(LlmFailure.TIMEOUT);
    assertThat(tookMs).as("the timeout is honoured").isLessThan(1400);
  }

  @Test
  void anAnswerWithoutTextIsInvalid() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(com.github.tomakehurst.wiremock.client.WireMock.aResponse()
        .withStatus(200).withHeader("Content-Type", "application/json")
        .withBody("{\"id\":\"m\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-haiku-5-5\","
            + "\"content\":[],\"stop_reason\":\"refusal\",\"stop_sequence\":null,"
            + "\"usage\":{\"input_tokens\":10,\"output_tokens\":0}}")));

    LlmCallException e = catchThrowableOfType(LlmCallException.class, () -> client.call(request(), Duration.ofSeconds(2)));

    assertThat(e.failure()).isEqualTo(LlmFailure.INVALID_JSON);
  }

  @Test
  void configuredOnlyWithARealKey() {
    assertThat(client.configured()).isTrue();
    assertThat(new AnthropicClient(new LlmProperties.Provider("", ModelStubs.SERVER.baseUrl(), "claude-haiku-5-5",
        BigDecimal.ONE, BigDecimal.ONE)).configured()).isFalse();
    assertThat(new AnthropicClient(new LlmProperties.Provider("REPLACE_ME", ModelStubs.SERVER.baseUrl(),
        "claude-haiku-5-5", BigDecimal.ONE, BigDecimal.ONE)).configured()).isFalse();
  }
}
