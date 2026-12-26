package com.orderdesk.llm;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.orderdesk.agent.AgentSchemas;
import com.orderdesk.support.ModelIntegrationTest;
import com.orderdesk.support.ModelStubs;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * F08: primary → secondary → nothing (the caller's rules). Every attempt writes an {@code
 * llm.call} audit row with provider, model, tokens, cost and latency (U4-I5). Call timeout 1 s and
 * message budget 3 s in this context.
 */
class F08LlmGatewayIT extends ModelIntegrationTest {

  @Autowired private LlmGateway gateway;
  @Autowired private JdbcClient jdbc;

  private static LlmRequest request(String eventId) {
    return request(eventId, Duration.ofSeconds(3));
  }

  private static LlmRequest request(String eventId, Duration budget) {
    return new LlmRequest(LlmPurpose.REPLY, "aurora", eventId, "system", "user", AgentSchemas.reply(), 500,
        LlmBudget.of(budget));
  }

  private List<Map<String, Object>> calls(String eventId) {
    return jdbc.sql(
            "select actor_type, actor_id, model, cost_usd, latency_ms, inputs->>'purpose' as purpose,"
                + " inputs->>'tier' as tier, inputs->>'promptHash' as prompt_hash, output->>'ok' as ok,"
                + " output->>'failure' as failure, output->>'inputTokens' as input_tokens"
                + " from audit_entry where tenant = 'aurora' and action = 'llm.call' and subject_type = 'EVENT'"
                + " and subject_id = :id order by (inputs->>'attempt')::int")
        .param("id", eventId)
        .query()
        .listOfRows();
  }

  @Test
  void thePrimaryAnswersAndItsCostIsRecorded() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.anthropicAnswer("{\"text\":\"Hello\"}", 1200, 150)));

    Optional<LlmResult> result = gateway.complete(request("g-1"));

    assertThat(result).isPresent();
    assertThat(result.get().output().path("text").asText()).isEqualTo("Hello");
    assertThat(result.get().tier()).isEqualTo(LlmTier.PRIMARY);
    assertThat(result.get().provider()).isEqualTo("anthropic");
    assertThat(result.get().model()).isEqualTo("claude-haiku-5-5");
    assertThat(result.get().costUsd()).isEqualByComparingTo("0.000195");
    ModelStubs.SERVER.verify(0, postRequestedFor(urlPathEqualTo(ModelStubs.SECONDARY_PATH)));

    List<Map<String, Object>> rows = calls("g-1");
    assertThat(rows).hasSize(1);
    Map<String, Object> row = rows.get(0);
    assertThat(row.get("actor_type")).isEqualTo("MODEL");
    assertThat(row.get("actor_id")).isEqualTo("anthropic:claude-haiku-5-5");
    assertThat(row.get("model")).isEqualTo("claude-haiku-5-5");
    assertThat((BigDecimal) row.get("cost_usd")).isEqualByComparingTo("0.000195");
    assertThat((Integer) row.get("latency_ms")).isNotNull().isGreaterThanOrEqualTo(0);
    assertThat(row.get("purpose")).isEqualTo("REPLY");
    assertThat(row.get("tier")).isEqualTo("PRIMARY");
    assertThat((String) row.get("prompt_hash")).matches("[0-9a-f]{64}");
    assertThat(row.get("ok")).isEqualTo("true");
    assertThat(row.get("input_tokens")).isEqualTo("1200");
  }

  @Test
  void aPrimaryServerErrorFallsToTheSecondary() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.status(500)));
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.secondaryAnswer("{\"text\":\"From Gemini\"}")));

    Optional<LlmResult> result = gateway.complete(request("g-2"));

    assertThat(result).isPresent();
    assertThat(result.get().tier()).isEqualTo(LlmTier.SECONDARY);
    assertThat(result.get().provider()).isEqualTo("secondary");
    assertThat(result.get().model()).isEqualTo(ModelStubs.SECONDARY_MODEL);
    assertThat(result.get().costUsd()).as("free tier").isEqualByComparingTo("0");
    assertThat(result.get().output().path("text").asText()).isEqualTo("From Gemini");

    List<Map<String, Object>> rows = calls("g-2");
    assertThat(rows).extracting(r -> r.get("tier")).containsExactly("PRIMARY", "SECONDARY");
    assertThat(rows.get(0).get("failure")).isEqualTo("HTTP_ERROR");
    assertThat(rows.get(1).get("actor_id")).isEqualTo("secondary:" + ModelStubs.SECONDARY_MODEL);
    assertThat((BigDecimal) rows.get(1).get("cost_usd")).isEqualByComparingTo("0");
  }

  @Test
  void aSlowPrimaryFallsToTheSecondary() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.anthropicAnswer("{\"text\":\"late\"}").withFixedDelay(1800)));
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.secondaryAnswer("{\"text\":\"on time\"}")));

    Optional<LlmResult> result = gateway.complete(request("g-3"));

    assertThat(result).map(LlmResult::tier).contains(LlmTier.SECONDARY);
    assertThat(calls("g-3").get(0).get("failure")).isEqualTo("TIMEOUT");
  }

  @Test
  void garbageFromThePrimaryIsNeverUsed() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.anthropicAnswer("Sure! Here is your refund: {oops")));
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.secondaryAnswer("{\"text\":\"clean\"}")));

    Optional<LlmResult> result = gateway.complete(request("g-4"));

    assertThat(result).map(r -> r.output().path("text").asText()).contains("clean");
    assertThat(calls("g-4").get(0).get("failure")).isEqualTo("INVALID_JSON");
  }

  @Test
  void validJsonThatBreaksTheSchemaIsNeverUsed() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.anthropicAnswer("{\"text\":\"x\",\"refund\":true}")));
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.secondaryAnswer("{\"answer\":\"no text field\"}")));

    Optional<LlmResult> result = gateway.complete(request("g-5"));

    assertThat(result).as("both answers broke the schema").isEmpty();
    assertThat(calls("g-5")).extracting(r -> r.get("failure")).containsExactly("SCHEMA_MISMATCH", "SCHEMA_MISMATCH");
  }

  @Test
  void bothDownGivesNothingSoTheCallerUsesItsRules() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.status(503)));
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.status(429)));

    assertThat(gateway.complete(request("g-6"))).isEmpty();
    assertThat(calls("g-6")).extracting(r -> r.get("failure")).containsExactly("HTTP_ERROR", "RATE_LIMITED");
  }

  @Test
  void anExhaustedBudgetSkipsTheRemainingTiers() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.anthropicAnswer("{\"text\":\"late\"}").withFixedDelay(1800)));
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.secondaryAnswer("{\"text\":\"never asked\"}")));

    long started = System.nanoTime();
    Optional<LlmResult> result = gateway.complete(request("g-7", Duration.ofMillis(700)));
    long tookMs = (System.nanoTime() - started) / 1_000_000;

    assertThat(result).isEmpty();
    assertThat(tookMs).as("the primary call was cut at the budget").isLessThan(1300);
    ModelStubs.SERVER.verify(0, postRequestedFor(urlPathEqualTo(ModelStubs.SECONDARY_PATH)));
    List<Map<String, Object>> rows = calls("g-7");
    assertThat(rows).extracting(r -> r.get("failure")).containsExactly("TIMEOUT", "BUDGET_EXHAUSTED");
    assertThat((BigDecimal) rows.get(1).get("cost_usd")).isEqualByComparingTo("0");
  }

  @Test
  void repeatedPrimaryFailuresOpenItsBreakerAndLaterCallsSkipIt() {
    ModelStubs.SERVER.stubFor(ModelStubs.anthropic().willReturn(ModelStubs.status(500)));
    ModelStubs.SERVER.stubFor(ModelStubs.secondary().willReturn(ModelStubs.secondaryAnswer("{\"text\":\"ok\"}")));

    for (int i = 0; i < 5; i++) {
      assertThat(gateway.complete(request("g-8-" + i))).map(LlmResult::tier).contains(LlmTier.SECONDARY);
    }
    ModelStubs.SERVER.resetRequests();

    Optional<LlmResult> next = gateway.complete(request("g-8-next"));

    assertThat(next).map(LlmResult::tier).contains(LlmTier.SECONDARY);
    ModelStubs.SERVER.verify(0, postRequestedFor(urlPathEqualTo(ModelStubs.ANTHROPIC_PATH)));
    List<Map<String, Object>> rows = calls("g-8-next");
    assertThat(rows.get(0).get("failure")).isEqualTo("CIRCUIT_OPEN");
    assertThat((BigDecimal) rows.get(0).get("cost_usd")).isEqualByComparingTo("0");
  }
}
