package com.orderdesk.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import com.orderdesk.agent.AgentSchemas;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Code review U4 #1: a provider that throws something other than {@link LlmCallException} (bad
 * config, an SDK bug) is a failed attempt like any other: the next tier still answers, the
 * breaker gets its permission back, and an {@code llm.call} row is written.
 */
class F08GatewayUnexpectedErrorTest {

  private static LlmProperties.Provider provider(String model) {
    return new LlmProperties.Provider("key", "http://unused/", model, BigDecimal.ZERO, BigDecimal.ZERO);
  }

  private static LlmProvider throwing(RuntimeException error) {
    return new LlmProvider() {
      public String name() { return "anthropic"; }
      public String model() { return "claude-haiku-5-5"; }
      public boolean configured() { return true; }
      public ProviderReply call(LlmRequest request, Duration timeout) { throw error; }
    };
  }

  private static LlmProvider answering(String text) {
    return new LlmProvider() {
      public String name() { return "secondary"; }
      public String model() { return "gemini-test-flash"; }
      public boolean configured() { return true; }
      public ProviderReply call(LlmRequest request, Duration timeout) { return new ProviderReply(text, 10, 5); }
    };
  }

  private static LlmRequest request() {
    return new LlmRequest(LlmPurpose.REPLY, "aurora", "u-1", "s", "u", AgentSchemas.reply(), 100,
        LlmBudget.of(Duration.ofSeconds(3)));
  }

  @Test
  void anUnexpectedProviderErrorFallsThroughToTheNextTier() {
    CircuitBreakerRegistry breakers = CircuitBreakerRegistry.ofDefaults();
    LlmCallRecorder recorder = mock(LlmCallRecorder.class);
    LlmProperties properties =
        new LlmProperties(Duration.ofSeconds(1), Duration.ofSeconds(3), provider("p"), provider("s"));
    LlmGateway gateway = new LlmGateway(properties, breakers, recorder,
        throwing(new IllegalArgumentException("Illegal character in authority")), answering("{\"text\":\"ok\"}"));

    Optional<LlmResult> result = gateway.complete(request());

    assertThat(result).map(LlmResult::tier).contains(LlmTier.SECONDARY);
    ArgumentCaptor<LlmCallRecorder.Attempt> attempts = ArgumentCaptor.forClass(LlmCallRecorder.Attempt.class);
    verify(recorder, times(2)).record(attempts.capture());
    List<LlmCallRecorder.Attempt> rows = attempts.getAllValues();
    assertThat(rows.get(0).tier()).isEqualTo(LlmTier.PRIMARY);
    assertThat(rows.get(0).failure()).isEqualTo(LlmFailure.HTTP_ERROR);
    assertThat(rows.get(1).failure()).isNull();
    assertThat(breakers.circuitBreaker("llm-primary").getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
  }

  @Test
  void aHalfOpenBreakerGetsItsPermissionBack() {
    CircuitBreakerRegistry breakers = CircuitBreakerRegistry.of(
        CircuitBreakerConfig.custom().permittedNumberOfCallsInHalfOpenState(1).build());
    CircuitBreaker primary = breakers.circuitBreaker("llm-primary");
    primary.transitionToOpenState();
    primary.transitionToHalfOpenState();
    LlmProperties properties =
        new LlmProperties(Duration.ofSeconds(1), Duration.ofSeconds(3), provider("p"), provider("s"));
    LlmGateway gateway = new LlmGateway(properties, breakers, mock(LlmCallRecorder.class),
        throwing(new NullPointerException("sdk bug")), answering("{\"text\":\"ok\"}"));

    gateway.complete(request());

    // The one half-open call was recorded as a failure (not leaked), so the breaker re-opens
    // instead of staying half-open and rejecting every call.
    assertThat(primary.getState()).isEqualTo(CircuitBreaker.State.OPEN);
  }
}
