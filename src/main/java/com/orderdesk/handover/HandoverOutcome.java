package com.orderdesk.handover;

/** The open handover after a request, and whether this request opened it. */
public record HandoverOutcome(Handover handover, boolean opened) {}
