package com.orderdesk.llm;

/** A provider call that gave no usable answer, with the reason. */
public class LlmCallException extends RuntimeException {

  private final LlmFailure failure;

  public LlmCallException(LlmFailure failure, String message) {
    super(message);
    this.failure = failure;
  }

  public LlmCallException(LlmFailure failure, String message, Throwable cause) {
    super(message, cause);
    this.failure = failure;
  }

  public LlmFailure failure() {
    return failure;
  }
}
