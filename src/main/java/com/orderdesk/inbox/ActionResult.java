package com.orderdesk.inbox;

/** One action taken (or refused) for an event. */
public record ActionResult(
    ActionType type, String orderId, ActionOutcome result, String refundId) {}
