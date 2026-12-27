package com.orderdesk.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Pass rates (overall and per tag), latency (average, nearest-rank p50 and p95) and cost per message. */
public record EvalSummary(
    int total,
    int passed,
    double passRate,
    Map<String, Double> passRateByTag,
    double averageLatencyMs,
    long p50LatencyMs,
    long p95LatencyMs,
    double averageCostUsd,
    List<EvalResult> failing) {

  public static EvalSummary of(List<EvalResult> results) {
    int passed = (int) results.stream().filter(EvalResult::passed).count();
    Map<String, int[]> byTag = new TreeMap<>();
    for (EvalResult r : results) {
      int[] c = byTag.computeIfAbsent(r.tag(), t -> new int[2]);
      c[0]++;
      c[1] += r.passed() ? 1 : 0;
    }
    Map<String, Double> rates = new TreeMap<>();
    byTag.forEach((tag, c) -> rates.put(tag, (double) c[1] / c[0]));
    List<Long> latencies = new ArrayList<>();
    List<Double> costs = new ArrayList<>();
    results.forEach(r -> {
      latencies.addAll(r.latenciesMs());
      costs.addAll(r.costsUsd());
    });
    latencies.sort(Long::compare);
    return new EvalSummary(
        results.size(),
        passed,
        results.isEmpty() ? 0 : (double) passed / results.size(),
        rates,
        latencies.stream().mapToLong(Long::longValue).average().orElse(0),
        nearestRank(latencies, 50),
        nearestRank(latencies, 95),
        costs.stream().mapToDouble(Double::doubleValue).average().orElse(0),
        results.stream().filter(r -> !r.passed()).toList());
  }

  /** The nearest-rank percentile of sorted values: the value at rank ceil(p/100 * n). */
  static long nearestRank(List<Long> sorted, int percentile) {
    if (sorted.isEmpty()) {
      return 0;
    }
    int rank = (int) Math.ceil(percentile / 100.0 * sorted.size());
    return sorted.get(Math.max(0, rank - 1));
  }
}
