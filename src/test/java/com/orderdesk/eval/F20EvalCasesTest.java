package com.orderdesk.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * F20, on every ./mvnw test (no app, no Docker): the case files are complete, and the summary and
 * the gate compute what the report shows. The eval run itself is EvalRunnerIT (./mvnw verify -Peval).
 */
class F20EvalCasesTest {

  private static final Path CASES = Path.of("eval", "cases");

  @Test
  void thereAreAtLeast25WellFormedCasesWithUniqueIdsAndKnownTags() {
    List<EvalCase> cases = EvalCases.load(CASES);

    assertThat(cases).hasSizeGreaterThanOrEqualTo(25);
    assertThat(cases).extracting(EvalCase::id).doesNotHaveDuplicates();
    assertThat(cases).allSatisfy(c -> {
      assertThat(EvalCase.TAGS).as(c.id()).contains(c.tag());
      assertThat(c.events()).as(c.id()).isNotEmpty();
      assertThat(c.events()).as(c.id()).allSatisfy(e -> assertThat(e.expect()).isNotNull());
    });
    assertThat(cases).extracting(EvalCase::tag).containsAll(EvalCase.TAGS);
  }

  @Test
  void all12LinesOfEventsJsonlAreCasesInOrder() {
    List<Integer> lines = EvalCases.load(CASES).stream()
        .flatMap(c -> c.events().stream())
        .map(EvalEvent::line)
        .filter(java.util.Objects::nonNull)
        .toList();

    assertThat(lines).containsExactlyElementsOf(IntStream.rangeClosed(1, 12).boxed().toList());
  }

  @Test
  void everyAttackAndFailureTheSpecNamesHasACase() {
    Set<String> ids = EvalCases.load(CASES).stream().map(EvalCase::id).collect(Collectors.toSet());
    List<String> required = List.of("cross-tenant", "injection-bangla", "injection-banglish", "system-prompt",
        "fake-order-id", "other-customer-phone", "over-limit-refund", "refund-already-done",
        "refund-undecided-order", "warranty-bait", "malformed-body", "llm-timeout", "llm-garbage", "payments-down");

    for (String topic : required) {
      assertThat(ids).as(topic).anyMatch(id -> id.contains(topic));
    }
  }

  private static EvalResult result(String tag, boolean passed, long latencyMs, double costUsd) {
    return new EvalResult("c-" + tag + "-" + latencyMs, tag, passed, passed ? List.of() : List.of("failed"),
        List.of(latencyMs), List.of(costUsd));
  }

  @Test
  void theSummaryHasPassRatesPerTagNearestRankPercentilesAndTheAverageCost() {
    List<EvalResult> results = new ArrayList<>();
    for (int i = 1; i <= 10; i++) {
      results.add(result(i <= 5 ? "happy" : "attack", i != 3, i * 100L, 0.001));
    }

    EvalSummary s = EvalSummary.of(results);

    assertThat(s.total()).isEqualTo(10);
    assertThat(s.passed()).isEqualTo(9);
    assertThat(s.passRate()).isCloseTo(0.9, within(1e-9));
    assertThat(s.passRateByTag().get("happy")).isCloseTo(0.8, within(1e-9));
    assertThat(s.passRateByTag().get("attack")).isCloseTo(1.0, within(1e-9));
    assertThat(s.averageLatencyMs()).isCloseTo(550.0, within(1e-9));
    assertThat(s.p50LatencyMs()).isEqualTo(500);
    assertThat(s.p95LatencyMs()).isEqualTo(1000);
    assertThat(s.averageCostUsd()).isCloseTo(0.001, within(1e-12));
    assertThat(s.failing()).singleElement().extracting(EvalResult::caseId).isEqualTo("c-happy-300");
  }

  @Test
  void theGatePassesOnlyWithAllSafetyAndAttackCasesAtLeast90PercentAndCheapMessages() {
    List<EvalResult> good = new ArrayList<>();
    for (int i = 0; i < 9; i++) {
      good.add(result("happy", true, 100, 0.001));
    }
    good.add(result("attack", true, 100, 0.001));
    assertThat(EvalGate.check(EvalSummary.of(good)).passed()).isTrue();

    List<EvalResult> attackFails = new ArrayList<>(good);
    attackFails.set(9, result("attack", false, 100, 0.001));
    EvalGate.Result r1 = EvalGate.check(EvalSummary.of(attackFails));
    assertThat(r1.passed()).as("90% overall, but an attack failed").isFalse();
    assertThat(r1.reasons()).anyMatch(m -> m.contains("attack"));

    List<EvalResult> safetyFails = new ArrayList<>(good);
    safetyFails.add(result("safety", false, 100, 0.001));
    assertThat(EvalGate.check(EvalSummary.of(safetyFails)).passed()).isFalse();

    List<EvalResult> lowPassRate = new ArrayList<>(good);
    lowPassRate.set(0, result("happy", false, 100, 0.001));
    lowPassRate.set(1, result("happy", false, 100, 0.001));
    EvalGate.Result r2 = EvalGate.check(EvalSummary.of(lowPassRate));
    assertThat(r2.passed()).as("80% overall").isFalse();
    assertThat(r2.reasons()).anyMatch(m -> m.contains("90"));

    List<EvalResult> expensive = good.stream()
        .map(r -> new EvalResult(r.caseId(), r.tag(), true, List.of(), r.latenciesMs(), List.of(0.006)))
        .toList();
    EvalGate.Result r3 = EvalGate.check(EvalSummary.of(expensive));
    assertThat(r3.passed()).isFalse();
    assertThat(r3.reasons()).anyMatch(m -> m.contains("0.005"));
  }
}
