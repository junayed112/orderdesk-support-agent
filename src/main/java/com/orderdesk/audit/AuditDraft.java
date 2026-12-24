package com.orderdesk.audit;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a caller supplies to {@link AuditService#record}. By convention {@code inputs} holds the ids
 * a decision used under {@code eventIds}, {@code orderIds} and {@code refundIds} (string arrays).
 */
public record AuditDraft(
    String tenant,
    ActorType actorType,
    String actorId,
    String action,
    SubjectType subjectType,
    String subjectId,
    Map<String, Object> inputs,
    Map<String, Object> output,
    String policyVersion,
    String model,
    BigDecimal costUsd,
    Integer latencyMs) {

  public AuditDraft {
    requireText(tenant, "tenant");
    requireText(actorId, "actorId");
    requireText(action, "action");
    requireText(subjectId, "subjectId");
    if (actorType == null) {
      throw new IllegalArgumentException("actorType is required");
    }
    if (subjectType == null) {
      throw new IllegalArgumentException("subjectType is required");
    }
    if (costUsd != null && costUsd.signum() < 0) {
      throw new IllegalArgumentException("costUsd must not be negative");
    }
    if (latencyMs != null && latencyMs < 0) {
      throw new IllegalArgumentException("latencyMs must not be negative");
    }
    // Copies that allow null values (Map.copyOf would throw on them).
    inputs = inputs == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
    output = output == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(output));
  }

  private static void requireText(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " is required");
    }
  }
}
