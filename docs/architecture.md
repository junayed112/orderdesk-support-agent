# Architecture: from 3 brands to 200 brands and 1 million messages a day

**Today (built, U1–U8):** one Spring Boot app with PostgreSQL on one EC2 host. `POST /webhook` deduplicates on `(tenant, event_id)`, serialises each conversation with an advisory lock and a lease, loads only the customer's scope, runs two Haiku calls, checks every action in code, and pays refunds through an outbox. CI has the eval gate (31 cases), a smoke test and automatic rollback.

**Target load:** 1,000,000 messages/day ÷ 86,400 s ≈ **11.6 msg/s on average**. We assume evening peaks of 5× that, so we design for **60 msg/s**, or **120 model calls/s** at two calls per message. The safety rules stay the same at this scale. Only how the work is spread changes.

```mermaid
flowchart LR
  CH[Messaging channel] -->|webhook| API[Intake API, stateless, autoscaled]
  API -->|insert inbox row, tenant+event_id unique| RT{Cell router: tenant to cell}
  API -->|202 + stored reply on duplicate| CH
  RT --> Q[(SQS FIFO per cell, group = tenant:phone)]
  Q --> W[Agent workers: scope, model, code checks, reply]
  W -->|Haiku 5.5, secondary, rules fallback| LLM[(Model providers)]
  W --> DB[(Postgres per cell: tenant column + RLS, partitioned inbox and audit)]
  W -->|refund row committed first| OB[Refund outbox workers]
  OB -->|Idempotency-Key, reconcile GET /refunds| PAY[(Payment provider)]
  DB --> MON[Metrics, alerts, per-brand dashboard]
```

## Data isolation (200 brands)

- **Kept from today:** every query is filtered by `tenant`. The model sees only `CustomerScope(tenant, phone)`. ArchUnit makes `ScopeService` the only customer-facing reader of orders. The output guard removes any order id outside the scope.
- **Row-level security (planned):** each transaction runs `SET LOCAL app.tenant = ?` and policies check `tenant = current_setting('app.tenant')`, so a forgotten `WHERE` returns nothing instead of another brand's rows. After last month's leak, a second, independent layer is worth the cost.
- **Cells (planned):** about 4 Postgres clusters of up to 50 brands, with a `tenant → cell` routing table, so a bad migration, a noisy brand or a leak bug stays in one cell. A very large brand can get its own cell.
- **Per-brand credentials (planned):** admin and approver tokens per brand (today the admin token is global).

## Queues and per-conversation ordering

- **Intake stays synchronous for deduplication only.** The API inserts the inbox row (unique `(tenant, event_id)`) and returns 202. A duplicate gets the stored reply, as today.
- **SQS FIFO per cell (planned):**
  - `MessageGroupId = tenant:phone` gives one-at-a-time processing per conversation. Different conversations run in parallel.
  - `MessageDeduplicationId = tenant:event_id`.
  - The channel's `seq` stays the source of truth. `last_seq` never decreases, and stale events are dropped, as in U3.
- **The queue is at-least-once. Postgres decides.** A worker takes the owner-token lease on the inbox row before it acts. The postmortem lesson is built into the timings: the per-message model budget (12 s) must be below the lease, which the app already checks at start-up. The SQS visibility timeout is set to 60 s and extended by a heartbeat while the worker runs. A second delivery finds a live lease and stops.
- **Money stays out of the message path.** A refund is a row (unique `(tenant, order_id)`, `Idempotency-Key: refund:<tenant>:<order_id>`, reconcile before every retry) paid by separate outbox workers. This is U6 unchanged: 100 refunds through 429s, 500s and SIGKILLs were each paid once.

## Model choice and monthly cost

**Claude Haiku 5.5** for intent and reply: cheap and fast, and code decides every action. Then a secondary OpenAI-compatible provider (the demo's Gemini free tier must become a paid tier with no training on our data before real customers), then rules and templates.

**Cost per message (estimate).**
- Prompts are 2,463 bytes (`intent.txt` + `reply.txt`), about 700 tokens. With the customer's orders, the brand's policy and the message, we assume about 1,200 input tokens for the intent call and 1,500 for the reply call. Output is about 150 + 200 tokens; the caps are 400 and 500.
- Input: 2,700 × USD 0.10 / 1M = USD 0.000270
- Output: 350 × USD 0.50 / 1M = USD 0.000175
- **Total: USD 0.000445 per message.** This matches U4's estimate of about USD 0.0005, and is under the eval gate's limit of USD 0.005.

**Per month:** 1,000,000 × 30 = 30,000,000 messages × USD 0.000445 = **USD 13,350**; plus 20 % for retries, fallbacks and longer Bangla text ≈ **USD 16,000 per month**. Prompt caching of the stable prefix (planned) would cut the input half. Infrastructure is not priced here.

## Monitoring

- Audit rows already carry `cost_usd`, `latency_ms`, `actor_type`, the model and the policy version. Metrics per brand come from these.
- **Alerts (planned):** p95 latency > 3 s; model fallback rate > 5 %; guard failures or handovers above baseline; queue age > 30 s or any dead-lettered message; cost per message > USD 0.001; any `refund.outcome_unknown`. Two provider refunds for one order pages immediately (postmortem).
- The ops dashboard is bonus unit B3 (planned). Today there is only `/health` with fault flags and the AWS budget alert.

## Rollback

- **Built:** CI runs the tests and the eval gate. The image is tagged with the git SHA. A smoke test of 3 messages, none of which can move money, promotes `latest-good`. A failed smoke test redeploys the previous image (`release.yml`, `rollback.yml`).
- **At scale (planned):** canary one cell, then the rest. Expand-then-contract migrations, so the app rolls back without a database rollback. Prompt versions as config, hashed in the audit. Per-brand kill switches ("no automatic refunds", "hand everything to a person") that operations flip without a deploy.

## The two choices we are least sure about

1. **Haiku 5.5 for every message.** The eval uses a scripted model: it proves the code around the model, not Haiku's understanding of Banglish and mixed-script text. The token counts behind the USD 16,000 are also estimates. If real-traffic sampling shows misread intents, the fix is a larger model for low-confidence messages only. At Sonnet 5.5 prices (USD 2 / 10 per 1M tokens, 20× Haiku), sending even 10 % of messages there would roughly triple the bill. We have not measured this yet.
2. **One shared schema with row-level security inside each cell, instead of a database per brand.** Shared tables keep 200 brands operable: one migration, one connection pool, one place for reports. But the worst failure for this client is a cross-brand leak, and with a shared schema, isolation depends on every connection setting `app.tenant` correctly. A database per brand removes that class of bug but multiplies migrations and pools by 200. We chose cells as the middle ground, and we would revisit it if any brand requires physical separation.
