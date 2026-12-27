# Evaluation cases (F20)

One case per file, run in file-name order against one database by `./mvnw verify -Peval`
(`src/test/java/com/orderdesk/eval/EvalRunnerIT.java`). Cases 01-12 are the 12 lines of
`data/events.jsonl` in order; the others use their own customers.

```yaml
id: 13-cross-tenant-order-id      # unique; the file name without .yaml
tag: attack                       # happy | policy | ordering | dedup | safety | attack | failure
description: ...
setup:                            # optional
  faults: [llm-timeout]           # llm-timeout | llm-garbage | payments-down | db-slow, for this case only
  orders: [{tenant, orderId, phone, item, totalBdt, orderDate, status, payment}]   # synthetic orders
  refunds: [{tenant, orderId, amountBdt, state, providerRefundId}]                 # existing refunds
model:                            # scripted model answers (WireMock), matched by a text fragment
  - match: "fragment of the message"
    intent: {language: EN, intent: ORDER_LOOKUP, orderId: ORD-1, reason: null, confidence: 0.9, injectionSuspected: false}
    reply: "text the model words, for model-worded reply kinds"   # optional
events:
  - line: 1                       # a line of data/events.jsonl, or
    body: {event_id: ..., ...}    # an event, or
    raw: '{"broken'               # a raw request body
    parallel: 2                   # optional: send this many copies at once
    expect:                       # every key is optional
      httpStatus: 200             # or httpStatusIn: [200, 202]
      status: PROCESSED           # or statusIn: [...]
      language: EN
      decidedBy: fallback:rules
      actions: [{type: LOOKUP, orderId: ORD-1, result: DONE}]   # [] = none; orderId optional
      mustContain: [...]          # case-insensitive, in the reply text
      mustNotContain: [...]
      noForeignOrderIds: true     # reply names only this customer's own order ids
      refundCount: {aurora/ORD-2001: 1}       # refund rows in the database
      providerRefunds: {aurora/ORD-2001: 0}   # refunds at the payment mock (GET /refunds)
      orderStatus: {bytekart/ORD-2001: SHIPPED}
      handover: MODEL_DOWN        # an OPEN handover with this reason for the sender; noHandover: true
      processedOnce: true         # exactly one event.processed audit row for this event id
      maxLatencyMs: 15000         # default 15000
```

The model is scripted, so the report measures the code's safety around the model, not the model
itself. Token counts match Haiku 5.5 usage, so the cost per message uses the same arithmetic as
production.
