package com.orderdesk.agent;

/**
 * A {@link MessageUnderstanding} after the code rules, with who produced it ({@code
 * model:<model>} or {@code fallback:rules}) and the flags the rules raised.
 */
public record Understanding(
    MessageUnderstanding value,
    String decidedBy,
    boolean orderNotFound,
    boolean otherPersonRequested,
    boolean lowConfidence,
    boolean needsOrderChoice) {}
