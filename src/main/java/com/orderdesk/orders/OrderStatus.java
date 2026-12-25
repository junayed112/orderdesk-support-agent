package com.orderdesk.orders;

/** Order status from the client's export. {@code UNKNOWN} marks a blank or unrecognised value. */
public enum OrderStatus {
  PLACED,
  PACKED,
  SHIPPED,
  DELIVERED,
  CANCELLED,
  UNKNOWN
}
