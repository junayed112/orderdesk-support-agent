package com.orderdesk.llm;

import com.orderdesk.core.resilience.Fault;
import com.orderdesk.core.resilience.FaultInjector;
import com.orderdesk.core.resilience.FaultProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * F08: tries the primary, then the secondary; empty means neither gave a usable answer and the
 * caller uses its rules or templates. A tier is skipped when it has no key (not audited), when the
 * message's budget is used up, or when its circuit breaker is open (both audited, cost 0). Each
 * call's timeout is {@code min(call-timeout, budget left)}. No retries within a tier. An answer is
 * used only when it parses as JSON and passes {@link JsonSchemaCheck} (U4-I2).
 */
@Service
public class LlmGateway {

  /** Below this, a call cannot usefully finish; the tier is skipped as {@code BUDGET_EXHAUSTED}. */
  static final Duration MIN_CALL_TIME = Duration.ofMillis(100);

  private static final Logger log = LoggerFactory.getLogger(LlmGateway.class);
  private static final ObjectMapper JSON = new ObjectMapper();

  private record Tier(LlmTier tier, LlmProvider provider, ModelPrices prices, CircuitBreaker breaker) {}

  private final List<Tier> tiers;
  private final LlmProperties properties;
  private final LlmCallRecorder recorder;
  private final FaultInjector faults;

  @Autowired
  public LlmGateway(
      LlmProperties properties, CircuitBreakerRegistry breakers, LlmCallRecorder recorder, FaultInjector faults) {
    this(
        properties,
        breakers,
        recorder,
        new AnthropicClient(properties.primary()),
        new SecondaryClient(properties.secondary()),
        faults);
  }

  /** With given providers (tests). */
  LlmGateway(
      LlmProperties properties,
      CircuitBreakerRegistry breakers,
      LlmCallRecorder recorder,
      LlmProvider primary,
      LlmProvider secondary) {
    this(properties, breakers, recorder, primary, secondary,
        new FaultInjector(new FaultProperties(java.util.List.of(), null)));
  }

  private LlmGateway(
      LlmProperties properties,
      CircuitBreakerRegistry breakers,
      LlmCallRecorder recorder,
      LlmProvider primary,
      LlmProvider secondary,
      FaultInjector faults) {
    this.faults = faults;
    this.properties = properties;
    this.recorder = recorder;
    this.tiers =
        List.of(
            new Tier(
                LlmTier.PRIMARY,
                primary,
                properties.primary().prices(),
                breakers.circuitBreaker("llm-primary")),
            new Tier(
                LlmTier.SECONDARY,
                secondary,
                properties.secondary().prices(),
                breakers.circuitBreaker("llm-secondary")));
    for (Tier t : tiers) {
      if (t.provider().configured()) {
        log.info("LLM {} tier: {} {}", t.tier(), t.provider().name(), t.provider().model());
      } else {
        log.warn("LLM {} tier ({}) has no key or model: skipped", t.tier(), t.provider().name());
      }
    }
  }

  /** True when at least one provider is configured. */
  public boolean anyConfigured() {
    return tiers.stream().anyMatch(t -> t.provider().configured());
  }

  public Optional<LlmResult> complete(LlmRequest request) {
    int attempt = 0;
    for (Tier t : tiers) {
      if (!t.provider().configured()) {
        continue;
      }
      attempt++;
      Duration remaining = request.budget().remaining();
      if (remaining.compareTo(MIN_CALL_TIME) < 0) {
        record(request, attempt, t, LlmFailure.BUDGET_EXHAUSTED, 0, 0, 0);
        continue;
      }
      if (!t.breaker().tryAcquirePermission()) {
        record(request, attempt, t, LlmFailure.CIRCUIT_OPEN, 0, 0, 0);
        continue;
      }
      Duration timeout = remaining.compareTo(properties.callTimeout()) < 0 ? remaining : properties.callTimeout();
      long started = System.nanoTime();
      ProviderReply reply = null;
      JsonNode output = null;
      LlmCallException failure = null;
      try {
        reply = call(t.provider(), request, timeout);
        output = parse(reply.text());
        List<String> errors = JsonSchemaCheck.check(request.schema(), output);
        if (!errors.isEmpty()) {
          throw new LlmCallException(LlmFailure.SCHEMA_MISMATCH, String.join("; ", errors));
        }
      } catch (LlmCallException e) {
        failure = e;
      } catch (RuntimeException e) {
        // Any other provider error (bad config, an SDK bug) is a failed attempt too: never let it
        // skip the next tier and the rules, and always give the breaker permission back.
        failure =
            new LlmCallException(
                LlmFailure.HTTP_ERROR, "unexpected provider error: " + e.getClass().getSimpleName(), e);
      }
      long latency = elapsedMillis(started);
      int in = reply == null ? 0 : reply.inputTokens();
      int out = reply == null ? 0 : reply.outputTokens();
      if (failure == null) {
        t.breaker().onSuccess(latency, TimeUnit.MILLISECONDS);
        record(request, attempt, t, null, in, out, latency);
        return Optional.of(
            new LlmResult(
                output,
                t.tier(),
                t.provider().name(),
                t.provider().model(),
                in,
                out,
                t.prices().cost(in, out),
                latency));
      }
      t.breaker().onError(latency, TimeUnit.MILLISECONDS, failure);
      log.warn("LLM {} {} failed for {}/{}: {} ({})", t.tier(), t.provider().name(), request.tenant(),
          request.eventId(), failure.failure(), failure.getMessage());
      record(request, attempt, t, failure.failure(), in, out, latency);
    }
    return Optional.empty();
  }

  private void record(LlmRequest request, int attempt, Tier t, LlmFailure failure, int in, int out, long latency) {
    recorder.record(
        new LlmCallRecorder.Attempt(
            request, attempt, t.tier(), t.provider(), failure, in, out, t.prices().cost(in, out), latency));
  }

  /**
   * The provider call, unless a fault is injected (F19): {@code llm-timeout} waits for the call's
   * timeout and fails as one; {@code llm-garbage} answers text that is not JSON. Both count like
   * real failures (breaker, audit).
   */
  private ProviderReply call(LlmProvider provider, LlmRequest request, Duration timeout) {
    if (faults.active(Fault.LLM_TIMEOUT)) {
      FaultInjector.sleep(timeout);
      throw new LlmCallException(LlmFailure.TIMEOUT, "injected fault: llm-timeout");
    }
    if (faults.active(Fault.LLM_GARBAGE)) {
      return new ProviderReply("<<injected fault: llm-garbage>> {{ not json", 0, 0);
    }
    return provider.call(request, timeout);
  }

  private static JsonNode parse(String text) {
    try {
      JsonNode node = JSON.readTree(text.strip());
      if (node == null || node.isMissingNode()) {
        throw new LlmCallException(LlmFailure.INVALID_JSON, "empty answer");
      }
      return node;
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new LlmCallException(LlmFailure.INVALID_JSON, "answer is not JSON", e);
    }
  }

  private static long elapsedMillis(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
