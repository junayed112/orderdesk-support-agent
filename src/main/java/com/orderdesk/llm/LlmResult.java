package com.orderdesk.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;

/** A usable answer: parsed and schema-checked JSON, and who produced it at what cost. */
public record LlmResult(
    JsonNode output,
    LlmTier tier,
    String provider,
    String model,
    int inputTokens,
    int outputTokens,
    BigDecimal costUsd,
    long latencyMs) {}
