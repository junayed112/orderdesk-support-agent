package com.orderdesk.approvals;

import java.util.UUID;

/** The refund after a decision. */
public record DecisionResponse(UUID refundId, String tenant, String orderId, long amountBdt, String state,
    String decidedBy) {}
