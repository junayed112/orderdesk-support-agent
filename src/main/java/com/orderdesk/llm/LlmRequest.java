package com.orderdesk.llm;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * One model call. {@code system} and {@code user} are the prompt as sent (the customer text is
 * inside {@code user}, delimited); {@code schema} is what the answer must match.
 */
public record LlmRequest(
    LlmPurpose purpose,
    String tenant,
    String eventId,
    String system,
    String user,
    JsonNode schema,
    int maxTokens,
    LlmBudget budget) {}
