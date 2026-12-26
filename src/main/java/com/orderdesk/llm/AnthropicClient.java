package com.orderdesk.llm;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.ObjectMappers;
import com.anthropic.core.RequestOptions;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.ThinkingConfigDisabled;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderdesk.core.config.SecretValues;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Primary provider: the Anthropic Messages API through the official SDK. Structured output with our
 * schema, thinking off (cheap and fast for this short task), no sampling parameters, and no SDK
 * retries: the gateway's next tier is the retry.
 */
public class AnthropicClient implements LlmProvider {

  public static final String DEFAULT_BASE_URL = "https://api.anthropic.com";

  /** Keywords the API's structured output may reject; {@link JsonSchemaCheck} enforces them. */
  private static final java.util.Set<String> CODE_ONLY_KEYWORDS =
      java.util.Set.of("pattern", "maxLength", "minLength", "minimum", "maximum");

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ExecutorService CALLS = Executors.newVirtualThreadPerTaskExecutor();

  private final LlmProperties.Provider provider;
  private final com.anthropic.client.AnthropicClient client;

  public AnthropicClient(LlmProperties.Provider provider) {
    this.provider = provider;
    this.client =
        configured()
            ? AnthropicOkHttpClient.builder()
                .apiKey(provider.apiKey())
                .baseUrl(provider.baseUrl().isBlank() ? DEFAULT_BASE_URL : provider.baseUrl())
                .maxRetries(0)
                .timeout(Duration.ofSeconds(6))
                .build()
            : null;
    if (client != null) {
      warmUp();
    }
  }

  private static final Object WARM_LOCK = new Object();
  private static boolean warm;

  /**
   * Loads the SDK's JSON mapping once per JVM (several seconds cold), so the first real call is
   * not cut by its timeout. Local work only: no request is sent.
   */
  private static void warmUp() {
    synchronized (WARM_LOCK) {
      if (warm) {
        return;
      }
      try {
        MessageCreateParams sample =
            MessageCreateParams.builder()
                .model("warm-up")
                .maxTokens(1)
                .system("s")
                .addUserMessage("u")
                .thinking(ThinkingConfigDisabled.builder().build())
                .outputConfig(
                    OutputConfig.builder()
                        .format(
                            JsonOutputFormat.builder()
                                .schema(JsonOutputFormat.Schema.builder().build())
                                .build())
                        .build())
                .build();
        ObjectMappers.jsonMapper().writeValueAsString(sample._body());
        Message m =
            ObjectMappers.jsonMapper()
                .readValue(
                    "{\"id\":\"m\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"w\","
                        + "\"content\":[{\"type\":\"text\",\"text\":\"{}\"}],\"stop_reason\":\"end_turn\","
                        + "\"stop_sequence\":null,\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}",
                    Message.class);
        m.content().forEach(block -> block.text().ifPresent(t -> t.text()));
        m.usage().inputTokens();
      } catch (Exception e) {
        // Only an optimisation: a failure here shows up again, and is handled, on the real call.
      }
      warm = true;
    }
  }

  @Override
  public String name() {
    return "anthropic";
  }

  @Override
  public String model() {
    return provider.model();
  }

  @Override
  public boolean configured() {
    return SecretValues.configured(provider.apiKey()) && !provider.model().isBlank();
  }

  @Override
  public ProviderReply call(LlmRequest request, Duration timeout) {
    if (client == null) {
      throw new LlmCallException(LlmFailure.HTTP_ERROR, "anthropic is not configured");
    }
    MessageCreateParams params =
        MessageCreateParams.builder()
            .model(provider.model())
            .maxTokens(request.maxTokens())
            .system(request.system())
            .addUserMessage(request.user())
            .thinking(ThinkingConfigDisabled.builder().build())
            .outputConfig(
                OutputConfig.builder()
                    .format(JsonOutputFormat.builder().schema(schema(request.schema())).build())
                    .build())
            .build();
    // The SDK's own timeout, plus a hard deadline around the call: the timeout holds even while the
    // SDK is still starting up or a response is half read.
    Future<Message> call =
        CALLS.submit(
            () -> client.messages().create(params, RequestOptions.builder().timeout(timeout).build()));
    Message message;
    try {
      message = call.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      call.cancel(true);
      throw new LlmCallException(LlmFailure.TIMEOUT, "anthropic timeout", e);
    } catch (InterruptedException e) {
      call.cancel(true);
      Thread.currentThread().interrupt();
      throw new LlmCallException(LlmFailure.TIMEOUT, "anthropic interrupted", e);
    } catch (ExecutionException wrapped) {
      throw failure(wrapped.getCause());
    }
    String text =
        message.content().stream()
            .flatMap(block -> block.text().stream())
            .map(t -> t.text())
            .collect(Collectors.joining());
    if (text.isBlank()) {
      throw new LlmCallException(LlmFailure.INVALID_JSON, "anthropic answer has no text");
    }
    return new ProviderReply(
        text, (int) message.usage().inputTokens(), (int) message.usage().outputTokens());
  }

  private static LlmCallException failure(Throwable e) {
    if (e instanceof RateLimitException) {
      return new LlmCallException(LlmFailure.RATE_LIMITED, "anthropic 429", e);
    }
    if (e instanceof AnthropicServiceException s) {
      return new LlmCallException(LlmFailure.HTTP_ERROR, "anthropic " + s.statusCode(), e);
    }
    if (e instanceof AnthropicIoException) {
      return new LlmCallException(
          isTimeout(e) ? LlmFailure.TIMEOUT : LlmFailure.HTTP_ERROR, "anthropic io", e);
    }
    return new LlmCallException(LlmFailure.INVALID_JSON, "anthropic unreadable answer", e);
  }

  private static boolean isTimeout(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof InterruptedIOException) {
        return true;
      }
    }
    return false;
  }

  @SuppressWarnings("unchecked")
  private static JsonOutputFormat.Schema schema(JsonNode schema) {
    Map<String, Object> map = (Map<String, Object>) strip(JSON.convertValue(schema, Map.class));
    JsonOutputFormat.Schema.Builder builder = JsonOutputFormat.Schema.builder();
    map.forEach((k, v) -> builder.putAdditionalProperty(k, JsonValue.from(v)));
    return builder.build();
  }

  @SuppressWarnings("unchecked")
  private static Object strip(Object node) {
    if (node instanceof Map<?, ?> m) {
      Map<String, Object> copy = new LinkedHashMap<>();
      ((Map<String, Object>) m)
          .forEach(
              (k, v) -> {
                if (!CODE_ONLY_KEYWORDS.contains(k) || "properties".equals(k)) {
                  copy.put(k, strip(v));
                }
              });
      return copy;
    }
    if (node instanceof java.util.List<?> list) {
      return list.stream().map(AnthropicClient::strip).toList();
    }
    return node;
  }
}
