package com.orderdesk.inbox;

import com.orderdesk.agent.Understanding;

/**
 * The decision taken in the conversation turn, stored on {@code inbound_event.decision} before the
 * reply is composed. A takeover after a crash resumes from it and never decides again (U4-I7).
 */
public record StoredDecision(
    Understanding understanding, Arrival arrival, int previousLastSeq, HandlerResult result) {}
