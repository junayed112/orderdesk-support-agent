package com.orderdesk.payments;

/** A refund as the provider holds it ({@code GET /refunds} or a {@code POST /refund} 200). */
public record ProviderRefund(String tenant, String orderId, long amountBdt, String refundId) {}
