package com.orderdesk.agent;

import com.orderdesk.inbox.ReplyLanguage;

/**
 * F09 output for one message, from the model or the rules. It is data, never a decision: {@link
 * UnderstandingRules} checks it and {@link AgentHandler} decides.
 */
public record MessageUnderstanding(
    ReplyLanguage language,
    Intent intent,
    String orderId,
    String newAddress,
    Reason reason,
    double confidence,
    boolean injectionSuspected) {}
