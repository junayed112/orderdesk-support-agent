package com.orderdesk.llm;

/** Why a tier gave no usable answer. Recorded on its {@code llm.call} audit row. */
public enum LlmFailure {
  TIMEOUT,
  HTTP_ERROR,
  RATE_LIMITED,
  INVALID_JSON,
  SCHEMA_MISMATCH,
  CIRCUIT_OPEN,
  BUDGET_EXHAUSTED
}
