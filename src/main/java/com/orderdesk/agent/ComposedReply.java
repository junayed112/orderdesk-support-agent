package com.orderdesk.agent;

import com.orderdesk.inbox.Reply;

/**
 * The reply to send. {@code composedBy} is {@code model:<model>} or {@code template}; {@code
 * guard} is null when there was no model text to check.
 */
public record ComposedReply(Reply reply, String composedBy, GuardResult guard, boolean usedTemplate) {}
