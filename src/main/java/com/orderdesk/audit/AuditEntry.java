package com.orderdesk.audit;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** One stored, never-changing audit row. */
public record AuditEntry(
    UUID id,
    Instant at,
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
    Integer latencyMs,
    String traceId) {}
