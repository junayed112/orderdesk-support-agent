package com.orderdesk.inbox;

import java.util.List;

/** The {@code 200} body of {@code POST /webhook} (the F05 contract). */
public record WebhookResponse(
    String eventId,
    EventStatus status,
    Reply reply,
    List<ActionResult> actions,
    String decidedBy,
    String policyVersion,
    String traceId) {}
