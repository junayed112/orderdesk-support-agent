package com.orderdesk.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.orderdesk.core.config.SecretValues;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Secondary provider: any OpenAI-compatible chat-completions endpoint in JSON mode, used only when
 * its key, model and base URL are all set (no default endpoint). The demo uses Gemini Flash on
 * Google's free tier, which may use prompts for training: invented data only, never real customers. The answer is schema-checked by the gateway like the
 * primary's. One request per call, no retries.
 */
public class SecondaryClient implements LlmProvider {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final LlmProperties.Provider provider;
  private final HttpClient http;

  public SecondaryClient(LlmProperties.Provider provider) {
    this.provider = provider;
    this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
  }

  @Override
  public String name() {
    return "secondary";
  }

  @Override
  public String model() {
    return provider.model();
  }

  @Override
  public boolean configured() {
    // No default endpoint: the operator must name the provider explicitly, so a key alone never
    // sends customer messages to a free tier that may train on them.
    return SecretValues.configured(provider.apiKey())
        && !provider.model().isBlank()
        && !provider.baseUrl().isBlank();
  }

  @Override
  public ProviderReply call(LlmRequest request, Duration timeout) {
    ObjectNode body = JSON.createObjectNode();
    body.put("model", provider.model());
    body.putArray("messages")
        .add(JSON.createObjectNode().put("role", "system").put("content", request.system()))
        .add(JSON.createObjectNode().put("role", "user").put("content", request.user()));
    body.putObject("response_format").put("type", "json_object");
    body.put("max_tokens", request.maxTokens());

    String base = provider.baseUrl();
    HttpRequest httpRequest =
        HttpRequest.newBuilder(URI.create(base.endsWith("/") ? base : base + "/").resolve("chat/completions"))
            .timeout(timeout)
            .header("Authorization", "Bearer " + provider.apiKey())
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
            .build();
    // HttpRequest.timeout covers only the wait for the response headers; this deadline covers the
    // whole response, body included, so a provider that trickles its answer is cut off too.
    CompletableFuture<HttpResponse<String>> call =
        http.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    HttpResponse<String> response;
    try {
      response = call.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      call.cancel(true);
      throw new LlmCallException(LlmFailure.TIMEOUT, "secondary timeout", e);
    } catch (InterruptedException e) {
      call.cancel(true);
      Thread.currentThread().interrupt();
      throw new LlmCallException(LlmFailure.TIMEOUT, "secondary interrupted", e);
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      if (cause instanceof HttpTimeoutException) {
        throw new LlmCallException(LlmFailure.TIMEOUT, "secondary timeout", cause);
      }
      throw new LlmCallException(LlmFailure.HTTP_ERROR, "secondary io", cause);
    }
    if (response.statusCode() == 429) {
      throw new LlmCallException(LlmFailure.RATE_LIMITED, "secondary 429");
    }
    if (response.statusCode() / 100 != 2) {
      throw new LlmCallException(LlmFailure.HTTP_ERROR, "secondary " + response.statusCode());
    }
    try {
      JsonNode answer = JSON.readTree(response.body());
      JsonNode content = answer.path("choices").path(0).path("message").path("content");
      if (!content.isTextual() || content.asText().isBlank()) {
        throw new LlmCallException(LlmFailure.INVALID_JSON, "secondary answer has no content");
      }
      JsonNode usage = answer.path("usage");
      return new ProviderReply(
          content.asText(), usage.path("prompt_tokens").asInt(0), usage.path("completion_tokens").asInt(0));
    } catch (IOException e) {
      throw new LlmCallException(LlmFailure.INVALID_JSON, "secondary unreadable answer", e);
    }
  }
}
