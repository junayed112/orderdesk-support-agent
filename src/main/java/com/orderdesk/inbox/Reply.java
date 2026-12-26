package com.orderdesk.inbox;

/** The text sent back to the customer. */
public record Reply(ReplyLanguage language, String text) {}
