package com.orderdesk.orders;

/**
 * How far an imported row can be trusted. {@code CLEAN}: as exported. {@code FIXED}: reformatted
 * without changing meaning (see cleaning notes). {@code UNDECIDED}: something is missing or does
 * not add up; no automatic action may be taken on the order.
 */
public enum DataQuality {
  CLEAN,
  FIXED,
  UNDECIDED
}
