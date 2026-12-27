package com.orderdesk.approvals;

/** {@code POST /api/approvals/{refundId}/decision}: APPROVE or REJECT, with a reason (required to reject). */
public record DecisionRequest(String decision, String reason) {}
