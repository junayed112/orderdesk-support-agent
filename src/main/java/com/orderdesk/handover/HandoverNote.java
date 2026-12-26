package com.orderdesk.handover;

import java.time.Instant;

/** One entry in a handover's notes: the event that asked, why, and the customer's words. */
public record HandoverNote(Instant at, String eventId, HandoverReason reason, String text) {}
