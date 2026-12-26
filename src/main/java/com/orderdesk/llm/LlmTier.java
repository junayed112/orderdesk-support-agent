package com.orderdesk.llm;

/** The provider tiers, tried in this order. After them the caller uses its rules or templates. */
public enum LlmTier {
  PRIMARY,
  SECONDARY
}
