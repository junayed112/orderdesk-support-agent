package com.orderdesk.handover;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A person taking over one conversation, {@code (tenant, fromE164)}. */
public record Handover(
    UUID id,
    String tenant,
    String fromE164,
    HandoverReason reason,
    List<HandoverNote> notes,
    HandoverStatus status,
    String openedEventId,
    Instant createdAt,
    Instant closedAt,
    String closedBy) {}
