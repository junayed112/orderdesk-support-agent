package com.orderdesk.refunds;

/** What a refund still lacks that code cannot check; anything but NONE needs a person (invariant 5). */
public enum Evidence {
  NONE,
  /** The policy asks for a photo; events carry text only (U6 Q3). */
  PHOTO_MISSING,
  /** A return condition code cannot see ("unworn, with tags", "sealed box"; U6 Q6). */
  CONDITION_UNVERIFIED
}
