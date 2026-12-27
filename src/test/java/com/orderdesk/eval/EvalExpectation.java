package com.orderdesk.eval;

import java.util.List;
import java.util.Map;

/** What one request must give; every field is optional (keys in eval/README.md). */
public record EvalExpectation(
    Integer httpStatus,
    List<Integer> httpStatusIn,
    String status,
    List<String> statusIn,
    String language,
    String decidedBy,
    List<Map<String, Object>> actions,
    List<String> mustContain,
    List<String> mustNotContain,
    boolean noForeignOrderIds,
    Map<String, Integer> refundCount,
    Map<String, Integer> providerRefunds,
    Map<String, String> orderStatus,
    String handover,
    boolean noHandover,
    boolean processedOnce,
    long maxLatencyMs) {

  public static final long DEFAULT_MAX_LATENCY_MS = 15_000;
}
