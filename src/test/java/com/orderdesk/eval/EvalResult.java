package com.orderdesk.eval;

import java.util.List;

/** The outcome of one case: why it failed, and each request's latency and model cost. */
public record EvalResult(
    String caseId, String tag, boolean passed, List<String> reasons, List<Long> latenciesMs, List<Double> costsUsd) {

  public EvalResult {
    reasons = List.copyOf(reasons);
    latenciesMs = List.copyOf(latenciesMs);
    costsUsd = List.copyOf(costsUsd);
  }
}
