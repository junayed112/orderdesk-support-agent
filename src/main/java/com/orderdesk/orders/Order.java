package com.orderdesk.orders;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One imported order. Identity is {@code (tenant, orderId)}. {@code cleaningNotes} is null for a
 * CLEAN row; {@code importId} and {@code updatedAt} are null until the row is stored.
 */
public record Order(
    String tenant,
    String orderId,
    String phoneE164,
    String item,
    int qty,
    long totalBdt,
    LocalDate orderDate,
    OrderStatus status,
    PaymentMethod payment,
    DataQuality dataQuality,
    String cleaningNotes,
    String deliveryAddress,
    UUID importId,
    Instant updatedAt) {

  /** False when the data cannot be trusted enough for any automatic action. */
  public boolean actionable() {
    return dataQuality != DataQuality.UNDECIDED
        && status != OrderStatus.UNKNOWN
        && payment != PaymentMethod.UNKNOWN;
  }

  Order withImport(UUID id, Instant at) {
    return new Order(
        tenant,
        orderId,
        phoneE164,
        item,
        qty,
        totalBdt,
        orderDate,
        status,
        payment,
        dataQuality,
        cleaningNotes,
        deliveryAddress,
        id,
        at);
  }
}
