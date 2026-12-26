package com.orderdesk.llm;

import java.time.Duration;

/** One model provider. Implementations make exactly one HTTP request per call (no retries). */
public interface LlmProvider {

  /** Short name for audit rows: {@code anthropic} or {@code secondary}. */
  String name();

  String model();

  /** False when the key (or model) is unset or a placeholder: the tier is skipped. */
  boolean configured();

  /** Calls the provider once. Throws {@link LlmCallException} on any failure. */
  ProviderReply call(LlmRequest request, Duration timeout);
}
