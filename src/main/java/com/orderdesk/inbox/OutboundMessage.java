package com.orderdesk.inbox;

import java.time.Instant;
import java.util.UUID;

/** A message to a customer outside a webhook reply (U6 Q10: stored; no send channel here). */
public record OutboundMessage(
    UUID id, String tenant, String toE164, String text, String language, String cause, UUID refundId,
    Instant createdAt) {}
