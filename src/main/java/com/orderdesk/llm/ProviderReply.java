package com.orderdesk.llm;

/** A provider's raw answer text (expected to be JSON) and its token usage. */
public record ProviderReply(String text, int inputTokens, int outputTokens) {}
