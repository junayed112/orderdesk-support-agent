package com.orderdesk.eval;

import java.util.Map;

/** One request of a case: a line of data/events.jsonl, an event body, or a raw body. */
public record EvalEvent(Integer line, Map<String, Object> body, String raw, int parallel, EvalExpectation expect) {}
