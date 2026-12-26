package com.orderdesk.llm;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.orderdesk.agent.AgentSchemas;
import com.orderdesk.support.ModelStubs;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** F08 secondary: an OpenAI-compatible chat-completions endpoint (Gemini Flash, free tier). */
class F08SecondaryClientIT {

  private SecondaryClient client;

  @BeforeEach
  void setUp() {
    ModelStubs.SERVER.resetAll();
    client = new SecondaryClient(new LlmProperties.Provider(ModelStubs.SECONDARY_KEY,
        ModelStubs.SERVER.baseUrl() + "/openai/", ModelStubs.SECONDARY_MODEL, BigDecimal.ZERO, BigDecimal.ZERO));
  }

  private static LlmRequest request() {
    return new LlmRequest(LlmPurpose.REPLY, "bytekart", "s-1", "SYSTEM PROMPT TEXT", "USER CONTENT",
        AgentSchemas.reply(), 500, LlmBudget.of(Duration.ofSeconds(5)));
  }

  @Test
  void sendsAJsonModeChatRequestWithBearerAuth() {
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.secondaryAnswer("{\"text\":\"ok\"}", 900, 120)));

    ProviderReply reply = client.call(request(), Duration.ofSeconds(2));

    assertThat(reply.text()).isEqualTo("{\"text\":\"ok\"}");
    assertThat(reply.inputTokens()).isEqualTo(900);
    assertThat(reply.outputTokens()).isEqualTo(120);
    ModelStubs.SERVER.verify(1, postRequestedFor(urlPathEqualTo(ModelStubs.SECONDARY_PATH))
        .withHeader("Authorization", equalTo("Bearer " + ModelStubs.SECONDARY_KEY))
        .withRequestBody(matchingJsonPath("$.model", equalTo(ModelStubs.SECONDARY_MODEL)))
        .withRequestBody(matchingJsonPath("$.messages[0].role", equalTo("system")))
        .withRequestBody(matchingJsonPath("$.messages[0].content", equalTo("SYSTEM PROMPT TEXT")))
        .withRequestBody(matchingJsonPath("$.messages[1].role", equalTo("user")))
        .withRequestBody(matchingJsonPath("$.response_format.type", equalTo("json_object")))
        .withRequestBody(matchingJsonPath("$.max_tokens", equalTo("500"))));
  }

  @Test
  void failuresAreMappedWithNoHiddenRetry() {
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.status(503)));
    assertThat(catchThrowableOfType(LlmCallException.class, () -> client.call(request(), Duration.ofSeconds(2))).failure())
        .isEqualTo(LlmFailure.HTTP_ERROR);
    ModelStubs.SERVER.verify(1, postRequestedFor(urlPathEqualTo(ModelStubs.SECONDARY_PATH)));

    ModelStubs.SERVER.resetAll();
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.status(429)));
    assertThat(catchThrowableOfType(LlmCallException.class, () -> client.call(request(), Duration.ofSeconds(2))).failure())
        .as("free-tier rate limit")
        .isEqualTo(LlmFailure.RATE_LIMITED);
  }

  @Test
  void aSlowAnswerIsATimeout() {
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.secondaryAnswer("{}").withFixedDelay(1500)));
    assertThat(catchThrowableOfType(LlmCallException.class, () -> client.call(request(), Duration.ofMillis(400))).failure())
        .isEqualTo(LlmFailure.TIMEOUT);
  }

  @Test
  void anAnswerWithNoChoicesIsInvalid() {
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(com.github.tomakehurst.wiremock.client.WireMock.aResponse()
        .withStatus(200).withHeader("Content-Type", "application/json").withBody("{\"choices\":[]}")));
    assertThat(catchThrowableOfType(LlmCallException.class, () -> client.call(request(), Duration.ofSeconds(2))).failure())
        .isEqualTo(LlmFailure.INVALID_JSON);
  }

  @Test
  void notConfiguredWithoutKeyOrModel() {
    assertThat(client.configured()).isTrue();
    assertThat(new SecondaryClient(new LlmProperties.Provider("", ModelStubs.SERVER.baseUrl(), ModelStubs.SECONDARY_MODEL,
        BigDecimal.ZERO, BigDecimal.ZERO)).configured()).isFalse();
    assertThat(new SecondaryClient(new LlmProperties.Provider(ModelStubs.SECONDARY_KEY, ModelStubs.SERVER.baseUrl(), "",
        BigDecimal.ZERO, BigDecimal.ZERO)).configured()).isFalse();
  }

  /** Code review U4 #7: no default endpoint, so a key alone never sends data to a free tier. */
  @Test
  void notConfiguredWithoutAnExplicitBaseUrl() {
    assertThat(new SecondaryClient(new LlmProperties.Provider(ModelStubs.SECONDARY_KEY, "", ModelStubs.SECONDARY_MODEL,
        BigDecimal.ZERO, BigDecimal.ZERO)).configured()).isFalse();
  }

  /** Code review U4 #5: headers arrive at once, then the body trickles past the time limit. */
  @Test
  void aBodyThatTricklesPastTheLimitIsATimeout() {
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.secondaryAnswer("{\"text\":\"ok\"}")
        .withChunkedDribbleDelay(20, 2000)));

    long started = System.nanoTime();
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> client.call(request(), Duration.ofMillis(400)))
        .isInstanceOf(LlmCallException.class)
        .extracting(ex -> ((LlmCallException) ex).failure())
        .isEqualTo(LlmFailure.TIMEOUT);
    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(1500));
  }
}
