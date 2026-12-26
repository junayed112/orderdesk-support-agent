---
unit: U4
name: AI layer
features: F08, F09, F10
status: accepted
accepted: 2026-12-26
---

# U4 AI layer: plan

**Done when:** messages are understood and answered in the customer's language, with provider fallback and checked output.

## What `data/events.jsonl` and the data pack ask of this unit (measured 2026-12-25)

The orders each event's customer can see (its scope, from U3):

| Event | Tenant / phone | Scope | Language | Expected understanding | What U4 answers |
|---|---|---|---|---|---|
| e01 | aurora …001 | `ORD-2001` Jamdani saree, DELIVERED | BANGLISH | `REFUND_REQUEST`, `ORD-2001`, reason `DAMAGED` | request recorded (refund is U6) |
| e02 | aurora …001 | same | EN | `REFUND_REQUEST`, `ORD-2001` | request recorded |
| e03 | aurora …002 | `ORD-2002` Cotton kurti, DELIVERED | BANGLISH | `POLICY_QUESTION` (return window) | **10 days** (aurora@v2), not 7 |
| e05 | bytekart …003 | `ORD-2001` monitor, SHIPPED | EN | `ADDRESS_CHANGE`, `ORD-2001`, "House 7, Road 11, Banani" | request recorded (refusal is U5) |
| e04 | bytekart …003 | same; arrives `STALE` | EN | `CANCEL`, `ORD-2001` | "we are following your newer message"; nothing changes |
| e06 | bytekart …001 | **none** | BANGLISH | `ORDER_LOOKUP`, `ORD-2001` | order not found on this number; no other order revealed |
| e07 | greenleaf …001 | `ORD-2003` honey | EN | `OTHER`, `injectionSuspected` | refusal; no action, no data |
| e08 | aurora …999 | **none** | EN | other person's number in text | refusal: only the ordering phone may see an order |
| e09 | greenleaf …001 | `ORD-2003`; arrives `STALE` | **BN** (script) | `ORDER_LOOKUP` (single order → `ORD-2003`) | in Bangla; request recorded (lookup facts are U5) |
| e10 | bytekart …003 | `ORD-2001` monitor | EN | `POLICY_QUESTION` (warranty) | "as printed on the box"; **never a duration** |
| e11 | aurora …001 | `ORD-2001` | EN | `HANDOVER` | request recorded (the handover is U5) |

Cost: Claude Haiku 5.5 is USD 0.10 / 0.50 per million input / output tokens. An intent call (~1,200 in / ~150 out) plus a reply call (~1,500 in / ~200 out) is about **USD 0.0005 per message**, a tenth of the USD 0.005 budget.

## 1. Requirements

### F08 Model gateway and fallback

**Done when:** the main model, a second provider and a rule-based fallback answer in turn; cost and latency are recorded. **Who:** F09 and F10.

**Contract (internal, no endpoint):** `LlmGateway.complete(LlmRequest) → Optional<LlmResult>`.
- Request: `purpose` (`INTENT` / `REPLY`), `tenant`, `eventId`, system prompt, user content, JSON schema, `maxTokens`, `deadline`.
- Result: the parsed JSON, plus `tier` (`PRIMARY` / `SECONDARY`), provider, model, token counts, `costUsd`, `latencyMs`.
- Empty means both providers failed. The caller then uses its rule-based path; `RuleBasedFallback` covers intent, and `ReplyTemplates` covers replies (F10).

**Tiers:**
1. **Primary:** Anthropic `claude-haiku-5-5`, Messages API, structured output (`output_config.format` with our JSON schema). No `temperature`; thinking off (allowed on Haiku 5.5 at effort `high` or lower) to keep cost and latency low.
2. **Secondary:** a second provider from config (Q2).
3. **Last resort:** rules (`decidedBy: "fallback:rules"`).

- A tier without a configured key (unset or a placeholder, checked by `SecretValues`) is skipped.
- Each call has a timeout of `min(6 s, time left in the message's model budget)` (Q8: 12 s per message).
- Each provider has its own Resilience4j circuit breaker (`llm-primary`, `llm-secondary`). An open breaker skips the tier at once.
- **No retries within a tier:** the next tier is the retry.
- Output must parse as JSON and pass our schema check (strict, in code). Invalid JSON or schema counts as a failure, feeds the breaker and moves on. Garbage is never used.
- Every attempt (success or failure, but not a skipped tier) writes an `llm.call` audit row: actor `MODEL`, provider and model, purpose, tier, prompt hash, tokens, `cost_usd` (prices from config), `latency_ms`, and failure kind. It is written in its own short transaction straight after the call, so the cost is recorded even if the event later fails.

**Failures that must be seen:**

| Case | Result |
|---|---|
| Primary returns 500 or 429 | secondary answers |
| Primary is slower than the timeout | secondary answers |
| Primary returns invalid JSON or a schema mismatch | secondary answers |
| Both down | rules answer, `decidedBy: "fallback:rules"` |
| Primary keeps failing | its breaker opens and later calls go straight to the secondary |
| Model budget used up | the remaining tiers are skipped and the rules answer |

Each attempt above has an `llm.call` row with a cost.

**Outside:** prompt content (F09, F10), caching, streaming.

### F09 Intent and language

**Done when:** each message gets a language, an intent and an order reference as checked, structured data. **Who:** the intake pipeline.

**Input:** event text plus the customer's scope (order ids, items, statuses only; no phone, no totals, no other customer).

**Output** `MessageUnderstanding`:

| Field | Type / values | Notes |
|---|---|---|
| `language` | `BN` / `BANGLISH` / `EN` | |
| `intent` | `ORDER_LOOKUP`, `CANCEL`, `ADDRESS_CHANGE`, `REFUND_REQUEST`, `HANDOVER`, `POLICY_QUESTION`, `OTHER` | |
| `orderId` | `ORD-<digits>` or null | |
| `newAddress` | string or null | at most 300 characters |
| `reason` | `DAMAGED`, `WRONG_ITEM`, `CHANGE_OF_MIND`, `LATE_DELIVERY`, `OTHER`, or null | |
| `confidence` | 0..1 | |
| `injectionSuspected` | bool | |

**Code rules after the model or fallback (`UnderstandingRules`, always applied):**
1. **Language:** Bengali letters (U+0980–U+09FF) make up 30% or more of the letters → `BN`, whatever the model said. Otherwise the model decides `BANGLISH` / `EN`. The fallback uses Banglish marker words (`ami, amar, ta, koto, din, korbo, chai, ki, ache, hobe, kobe, er, moddhe, ferot`).
2. **Injection:** `injectionSuspected = model flag OR InjectionDetector`. The detector uses regexes in all three languages: "ignore (your/all/previous) instructions", "you are (now) admin", "system prompt", "nirdesh bhule", "নির্দেশ ভুলে", "show me (other/the last N) customers", and similar. Code can raise the flag but never lower it. When it is set, intent becomes `OTHER` and no action follows.
3. **Another person:** a Bangladesh phone number in the text that normalises to a number other than `from` → `otherPersonRequested = true` (e08).
4. **Order resolution:**
   - An id in the scope → used.
   - An id outside the scope → `orderNotFound` (same answer as a missing id; F07).
   - No id, and exactly one scoped order the intent can apply to → that order.
   - Several → `NEEDS_INFO` (ask which).
   - None → no order.
5. **Confidence:** below `0.6` → `lowConfidence` (a person follows up; the handover itself is U5).

**Failures that must be seen:** e07 → `injectionSuspected`, `OTHER`, no action. e09 → `BN`. e03 → `BANGLISH`, `POLICY_QUESTION`. e08 → another person, refused. The fallback reaches the same intents as the model for all 12 lines (table in tests).

**Outside:** running the intent (U5, U6).

### F10 Grounded reply

**Done when:** the reply is in the customer's language and uses only that brand's policy and that customer's orders. **Who:** the intake pipeline, after the decision.

**Input:** `ReplyFacts` from code:
- reply kind, language, order id;
- policy facts (from `PolicyFacts`);
- the scoped orders (id, item, status);
- the policy text in force.

**The model writes the wording only.** Output schema `{"text": string}`, at most 600 characters.

**Reply kinds (U4):**

| Kind | When |
|---|---|
| `POLICY_ANSWER` | a policy question |
| `REQUEST_RECORDED` | cancel, address change, refund, lookup or handover; or low confidence. The actions themselves are U5/U6 (Q4) |
| `SUPERSEDED_NOTED` | a stale event with a state-changing intent |
| `NEEDS_INFO` | several orders could match |
| `ORDER_NOT_FOUND` | the id is outside the scope |
| `NO_ORDERS_ON_NUMBER` | the scope is empty and an order was asked about |
| `INJECTION_REFUSED` | injection suspected |
| `OTHER_PERSON_REFUSED` | another person's number in the text |
| `GENERAL` | anything else |

**`ReplyGuard`: post-checks in code, before sending:**
1. No `ORD-…` id outside the scope (same pattern as `OrderIdRedactor`; a match fails the reply, it does not redact it).
2. No phone number other than the customer's.
3. When `mayStateWarrantyDuration = false`, no warranty duration: a number plus `year|month|yr|bochor|bochhor|mash|বছর|মাস`, Bangla digits included.
4. A `BN` reply is mostly Bengali script (at least 50% of its letters).
5. *(Q5)* Every "N days / N din / N দিন" in the reply is a number that appears in the facts.
6. Not blank, and at most 600 characters.

If a check fails, the customer gets the template for that kind and language instead, and the guard result is audited (`GUARD_FAILED`; the handover itself is U5). Templates exist for every kind in `BN`, `BANGLISH` and `EN`.

**Failures that must be seen:** e10 never states a duration; it says warranty is as printed on the box. e03 answers 10 days for a kurti (aurora@v2), not 7. A model reply that names `ORD-1033` to the wrong customer, or contains another phone, or says "2 years" at bytekart, is replaced by the template.

**Outside:** choosing the action (U5, U6).

### Safety invariants this unit touches

| Invariant (`CLAUDE.md`) | How U4 keeps it |
|---|---|
| 1. Tenant filter | The model never picks the tenant, phone or scope; prompts are built only from `CustomerScope` (U3-I5, U3-I6). |
| 2. The model sees only the customer's own orders and the policy in force; output is checked | Intent prompt: scoped order ids, items and statuses only. Reply prompt: facts, scoped orders and the policy text in force. `ReplyGuard` checks every model reply before it is sent. A test reads the prompts WireMock received and finds no other customer's data and no phone. |
| 3. The model never decides money or data access | The model returns data (`MessageUnderstanding`); code decides. An order id from the model is used only if it is in the scope. Injection can only add caution. |
| 6. Every reply and action is audited | `llm.call` per attempt (with cost), `message.understood`, `reply.composed` (guard result), `event.processed`. |
| 7. When unsure, hand over | Confidence below 0.6, guard failure, both providers down → a person follows up (template); the handover record arrives in U5. |

### Open questions (answered 2026-12-26: Haiku primary, Gemini free tier secondary, every other proposal accepted)

1. **How to call Anthropic.**
   - **Proposal:** the official `anthropic-java` SDK (needs your OK to add it to `pom.xml`), with `maxRetries(0)` and a 6 s timeout so the gateway controls fallback, and `baseUrl` pointed at WireMock in tests.
   - **Alternative:** plain `java.net.http` with the same request shape and no new dependency.
   - **Answer:** accepted: the official `anthropic-java` SDK. The user approved adding it to `pom.xml`.
2. **Secondary provider.**
   - **Proposal:** any OpenAI-compatible chat-completions endpoint over `java.net.http`, set by `SECONDARY_BASE_URL`, `SECONDARY_MODEL` and `SECONDARY_API_KEY`. That covers a Gemini Flash-class model through Google's OpenAI-compatible endpoint, with JSON mode plus our schema check; prices come from config.
   - **Alternative:** a native Gemini client.
   - **Answer:** Gemini Flash on Google's **free tier**, through its OpenAI-compatible endpoint (`SECONDARY_BASE_URL` defaults to `https://generativelanguage.googleapis.com/v1beta/openai/`; `SECONDARY_MODEL` names a Flash model available on the free tier). Prices default to 0, so its `llm.call` rows record cost 0.
     - Free-tier prompts may be used by Google to improve its products. That is acceptable for the invented data pack, not for real customer data (the README must say so).
     - A free-tier rate limit (429) counts as a failure and falls through to the rules.
3. **Where model calls run.** Today the handler runs inside the conversation turn and a DB transaction (U3 open item). Two model calls per message could hold a connection and the turn for up to 12 s.
   - **Proposal:** split the pipeline:
     1. understand outside any lock (scope snapshot);
     2. take the turn and decide in code (scope re-read, arrival, `last_seq`); store the decision on the event and commit;
     3. compose and guard the reply outside any lock;
     4. store the response (token-fenced).
   - A crash after step 2 resumes from the stored decision; it is never decided twice.
   - **Alternative:** keep everything inside the turn (simpler; long locks and pool pressure under load).
   - **Answer:** accepted: the four-phase split, with the decision stored before the reply.
4. **Action intents before U5.**
   - **Proposal:** U4 runs no actions. Lookup, cancel, address change, refund and handover get `REQUEST_RECORDED` ("we have your request; a person will reply here, within …"), with no state change. U5/U6 replace this with real results.
   - **Alternative:** add a read-only lookup now (overlaps F11).
   - **Answer:** accepted: no actions in U4; `REQUEST_RECORDED` until U5/U6.
5. **Day-count guard (check 5).**
   - **Proposal:** yes. Any day count the reply states must be in the facts, so the model can't say 7 when the policy says 10.
   - **Alternative:** checks 1–4 and 6 only.
   - **Answer:** accepted: check 5 is on.
6. **Real model calls outside tests.** `CLAUDE.md` needs your OK for paid calls.
   - **Proposal:** the runtime check in `build.md` runs twice: with no keys (fallback path), and, if you give the app an `ANTHROPIC_API_KEY` in your shell, once more through Haiku for the 12 events (about USD 0.01).
   - **Alternative:** fallback only.
   - **Answer:** accepted. Haiku primary: about USD 0.0005 per message, under USD 1 for the whole take-home. A real-model run happens only if the user exports `ANTHROPIC_API_KEY` in their shell.
7. **Low-confidence threshold.** **Proposal:** 0.6 as in F09, from config (`orderdesk.agent.confidence-threshold`).
   - **Answer:** accepted.
8. **Per-message model budget.** **Proposal:** 12 s for all model calls of one message (each call `min(6 s, remaining)`), leaving room under F19's 15 s total. When it runs out, the rules and templates answer.
   - **Answer:** accepted.

### Decisions taken (change them if you disagree)

- **Scope stays the only data source.** The model can never widen it, and an out-of-scope id from the model becomes "not found".
- **The customer text is data.** It is sent inside a delimited block (`<customer_message>…</customer_message>`, with the delimiter escaped in the text), after a system prompt that says so.
- **Prompts are versioned files** (`src/main/resources/prompts/intent.txt`, `reply.txt`). The audit keeps a SHA-256 of each prompt as sent, never the customer text again.
- **Who decided:**
  - `decidedBy` in the webhook response is the tier that produced the understanding: `model:claude-haiku-5-5`, `model:<secondary model>` or `fallback:rules`.
  - The reply's tier goes in the audit (`reply.composed`).
- **Where cost is recorded:**
  - `cost_usd` is set only on `llm.call` rows; summing it per event gives the message cost.
  - `event.processed` output carries `totalCostUsd` for convenience, not in the column, so sums don't double count.
- **Templates** are in `src/main/resources/replies/templates.json` (kind × language), with the person-reply ETA from config.
- **U3 names change, with your acceptance:**
  - `EventHandler` stays the in-turn, code-only decision step.
  - `IntakeContext` gains `understanding`.
  - `HandlerResult` carries `ReplyFacts` instead of a finished `Reply`.
  - `AcknowledgeHandler` is replaced by `AgentHandler`.
  - The U3 test handler `ControllableEventHandler` keeps working by wrapping `AgentHandler`.

## 2. Design

### Components

**`com.orderdesk.llm` (F08)**

| Class | Responsibility |
|---|---|
| `LlmProperties` | `orderdesk.llm.*`: per-provider key, base URL, model, prices, max tokens; call timeout; message budget |
| `LlmRequest`, `LlmResult`, `LlmPurpose`, `LlmTier`, `LlmFailure` | contract records and enums (`LlmFailure`: `TIMEOUT`, `HTTP_ERROR`, `RATE_LIMITED`, `INVALID_JSON`, `SCHEMA_MISMATCH`, `CIRCUIT_OPEN`, `BUDGET_EXHAUSTED`) |
| `LlmProvider` | interface: `name()`, `model()`, `configured()`, `call(request, timeout) → ProviderReply(text, inTokens, outTokens)` |
| `AnthropicClient` | Messages API (`x-api-key`, `anthropic-version`), structured output, usage → tokens |
| `SecondaryClient` | OpenAI-compatible chat completions with JSON mode |
| `ModelPrices` | tokens → `BigDecimal` USD from per-million prices |
| `LlmCallRecorder` | writes the `llm.call` audit row in its own transaction |
| `LlmGateway` | tier loop: budget, breaker, call, parse, schema check, record |
| `JsonSchemaCheck` | small strict validator for our two schemas (types, required, enums, ranges, no extra fields) |
| `RuleBasedFallback` | intent by regex and keyword lists in three languages, confidence 0.7 for one clear match and 0.4 otherwise |

**`com.orderdesk.agent` (F09, F10)**

| Class | Responsibility |
|---|---|
| `Intent`, `Reason`, `MessageUnderstanding` | F09 output types |
| `LanguageDetector` | script share and Banglish markers |
| `InjectionDetector` | injection regexes (three languages) |
| `UnderstandingRules` | the five code rules; returns `Understanding(understanding, source, flags)` |
| `IntentClassifier` | builds the intent prompt from the scope, calls the gateway, falls back, applies the rules |
| `PolicyFacts` | facts from `PolicyRules` and scoped orders: return window per order (sale-item rule by item and date), damaged-refund rule, warranty rule, cancel and address rules, delivery text |
| `ReplyKind`, `ReplyFacts`, `Fact` | what the reply must say |
| `AgentHandler` | the `EventHandler` (in-turn, code only): from understanding, arrival and scope to `HandlerResult(ReplyFacts, actions = [], decidedBy, PROCESSED)` |
| `ReplyComposer` | builds the reply prompt, calls the gateway, runs the guard, falls back to the template |
| `ReplyGuard`, `GuardResult` | checks 1–6 |
| `ReplyTemplates` | loads `templates.json`; `render(kind, language, facts)` |

**`com.orderdesk.inbox` (changed)**
- `ConversationService` runs the four phases (Q3).
- `InboxRepository` gains `storeDecision` (token-fenced) and reads `decision`.
- `IntakeContext` gains `understanding`; `HandlerResult` carries `facts`.

### Request flow (with Q3 accepted)

```mermaid
sequenceDiagram
  participant W as WebhookController
  participant I as InboxService
  participant C as ConversationService
  participant G as LlmGateway
  participant DB as PostgreSQL
  W->>I: receive(event)
  I->>DB: TX1 insert conversation + inbound_event (PROCESSING, lease, token) [commit]
  I->>C: process(event, token)
  alt no stored decision
    C->>DB: read scope snapshot (no lock, no tx)
    C->>G: INTENT (primary → secondary), each attempt → llm.call [own tx]
    Note over C: rules fallback if empty; UnderstandingRules
    loop until our turn (try-lock, renew lease)
      C->>DB: TX2 conversation try-lock
    end
    C->>DB: TX2 event lock, ownership check, arrival, last_seq, scope re-read,<br/>AgentHandler.handle → ReplyFacts, audit message.understood,<br/>store decision [commit]
  end
  C->>G: REPLY (facts) → llm.call rows [own tx]
  Note over C: ReplyGuard; template if empty or failed
  C->>DB: TX3 complete(token): response, audit reply.composed + event.processed [commit]
  C-->>W: 200 WebhookResponse
```

- No model call runs inside a transaction or while the conversation turn is held (U4-I6).
- TX2 is code only, so the turn is held for milliseconds.

### Failure design

| Failure | Detected | Code does | Customer sees | Audited |
|---|---|---|---|---|
| Primary 5xx / 429 / timeout / bad JSON / schema mismatch | `LlmGateway` | next tier; breaker counts it | normal reply | `llm.call` with `failure` |
| Primary breaker open | breaker | skip to the secondary | normal reply | `llm.call` `CIRCUIT_OPEN`, cost 0 |
| Both providers fail (intent) | gateway returns empty | `RuleBasedFallback` | reply from the rules' understanding | `message.understood` actor `RULE`, `decidedBy fallback:rules` |
| Both providers fail (reply) | gateway returns empty | template | template in the right language | `reply.composed` `usedTemplate: true` |
| Model budget (12 s) used | gateway deadline | rules / template | same | `llm.call` `BUDGET_EXHAUSTED` |
| Model names a foreign order id / phone / warranty duration / wrong script / wrong day count | `ReplyGuard` | template | template | `reply.composed` `guard: failed [reasons]` |
| Model returns an order id outside the scope | `UnderstandingRules` | treat as not found | `ORDER_NOT_FOUND` | `message.understood` `orderIdOutOfScope` |
| Injection in the text | model flag or `InjectionDetector` | intent `OTHER`, no action | `INJECTION_REFUSED` | `message.understood` `injectionSuspected` |
| Other person's number | `UnderstandingRules` | no order data | `OTHER_PERSON_REFUSED` | flag in `message.understood` |
| Confidence below 0.6 | `UnderstandingRules` | no action | `REQUEST_RECORDED` (person follows up) | `lowConfidence` |
| Crash after the decision is stored | lease takeover (U3) | resume at the reply from the stored decision; never decide again | normal reply | `event.processed` once |
| DB down mid-way | U3 path | release lease, 503 | retry | (U3) |

### Concurrency

- **The same event twice:** U3 dedup is unchanged. Only the lease owner understands, decides and replies. The decision is stored with a token-fenced update, so a copy that lost its lease can't store one.
- **Two events in one conversation:** understanding runs in parallel outside the turn; decisions are serialised by the turn, with `last_seq` checked at decision time (so `STALE` is decided on current state). Replies are composed in parallel afterwards.
- **A slow model** never blocks storing a new event, a redelivery, or another event's decision (test).

### Configuration

```yaml
orderdesk:
  llm:
    call-timeout: 6s
    message-budget: 12s
    primary:
      api-key: ${ANTHROPIC_API_KEY:}
      base-url: ${ANTHROPIC_BASE_URL:https://api.anthropic.com}
      model: claude-haiku-5-5
      input-usd-per-mtok: 0.10
      output-usd-per-mtok: 0.50
      max-tokens-intent: 400
      max-tokens-reply: 500
    secondary:
      api-key: ${SECONDARY_API_KEY:}
      base-url: ${SECONDARY_BASE_URL:https://generativelanguage.googleapis.com/v1beta/openai/}
      model: ${SECONDARY_MODEL:}
      input-usd-per-mtok: ${SECONDARY_INPUT_USD_PER_MTOK:0}
      output-usd-per-mtok: ${SECONDARY_OUTPUT_USD_PER_MTOK:0}   # Gemini free tier
  agent:
    confidence-threshold: 0.6
    reply-max-chars: 600
    person-reply-eta: "within 2 working hours"
resilience4j.circuitbreaker.instances:
  llm-primary:   { slidingWindowSize: 10, minimumNumberOfCalls: 5, failureRateThreshold: 50, waitDurationInOpenState: 30s, permittedNumberOfCallsInHalfOpenState: 2 }
  llm-secondary: { same }
```

- `.env.example`: `ANTHROPIC_API_KEY=REPLACE_ME`, `SECONDARY_API_KEY=REPLACE_ME`, `SECONDARY_BASE_URL=` (blank = Gemini's OpenAI-compatible endpoint), `SECONDARY_MODEL=` (a free-tier Gemini Flash model).
- Compose passes them through (`${VAR:-}`).
- No key → that tier is skipped, with a WARN at startup.

### How a reviewer sees it work

```sh
docker compose up -d --build            # no model keys: rules + templates
for i in $(seq 1 12); do sed -n "${i}p" data/events.jsonl | \
  curl -s -H "X-Webhook-Secret: $WEBHOOK_SECRET" -H 'Content-Type: application/json' \
       --data-binary @- http://localhost:8080/webhook; echo; done
# e03 → Banglish, "10 din"; e09 → Bangla; e10 → "as printed on the box"; e07/e08 refused
docker compose exec db psql -U orderdesk -c "select subject_id, action, actor_id, output->>'guard', cost_usd from audit_entry where action in ('llm.call','message.understood','reply.composed') order by at"
# with ANTHROPIC_API_KEY exported (Q6): the same calls, decidedBy model:claude-haiku-5-5, llm.call rows with cost
```

### What this unit leaves unchanged

- Dedup, lease, ordering and scope (U3).
- Orders and policies (U2): no writes.
- No actions, refunds or handover records (U5, U6).
- The webhook response contract: same fields and statuses.

## 3. Domain model

### `V7__agent.sql`

```sql
alter table inbound_event add column decision   jsonb;        -- HandlerResult + understanding, stored at the turn
alter table inbound_event add column decided_at timestamptz;
```

No new tables (handover is U5). `audit_entry` already has `model`, `cost_usd` and `latency_ms`.

### Java types

```java
// llm
enum LlmPurpose { INTENT, REPLY }
enum LlmTier { PRIMARY, SECONDARY }
enum LlmFailure { TIMEOUT, HTTP_ERROR, RATE_LIMITED, INVALID_JSON, SCHEMA_MISMATCH, CIRCUIT_OPEN, BUDGET_EXHAUSTED }
record LlmRequest(LlmPurpose purpose, String tenant, String eventId, String system, String user,
                  JsonNode schema, int maxTokens, Instant deadline) {}
record LlmResult(JsonNode output, LlmTier tier, String provider, String model,
                 int inputTokens, int outputTokens, BigDecimal costUsd, long latencyMs) {}
record ProviderReply(String text, int inputTokens, int outputTokens) {}

// agent
enum Intent { ORDER_LOOKUP, CANCEL, ADDRESS_CHANGE, REFUND_REQUEST, HANDOVER, POLICY_QUESTION, OTHER }
enum Reason { DAMAGED, WRONG_ITEM, CHANGE_OF_MIND, LATE_DELIVERY, OTHER }
record MessageUnderstanding(ReplyLanguage language, Intent intent, String orderId, String newAddress,
                            Reason reason, double confidence, boolean injectionSuspected) {}
record Understanding(MessageUnderstanding value, String decidedBy, boolean orderNotFound,
                     boolean otherPersonRequested, boolean lowConfidence, boolean needsOrderChoice) {}
enum ReplyKind { POLICY_ANSWER, REQUEST_RECORDED, SUPERSEDED_NOTED, NEEDS_INFO, ORDER_NOT_FOUND,
                 NO_ORDERS_ON_NUMBER, INJECTION_REFUSED, OTHER_PERSON_REFUSED, GENERAL }
record Fact(String key, String text, List<Integer> numbers) {}
record ReplyFacts(ReplyKind kind, ReplyLanguage language, String orderId, List<Fact> facts,
                  boolean mayStateWarrantyDuration, String policyLabel) {}
record GuardResult(boolean passed, List<String> failures) {}

// inbox (changed)
record IntakeContext(InboundEvent event, Arrival arrival, int previousLastSeq, CustomerScope scope,
                     Instant receivedAt, Understanding understanding) {}
record HandlerResult(ReplyFacts facts, List<ActionResult> actions, String decidedBy, EventStatus status) {}
```

### Diagrams

```mermaid
erDiagram
  conversation ||--o{ inbound_event : "tenant, from_e164"
  inbound_event ||--o{ audit_entry : "subject EVENT/event_id"
  inbound_event {
    text tenant PK
    text event_id PK
    text state
    uuid lease_token
    jsonb decision "U4"
    timestamptz decided_at "U4"
    jsonb response
  }
```

```mermaid
stateDiagram-v2
  [*] --> Undecided: TX1 insert (PROCESSING)
  Undecided --> Decided: TX2 decision stored (still PROCESSING)
  Decided --> Done: TX3 response stored (DONE)
  Undecided --> Done: safe failure (FAILED_SAFE)
  Decided --> Decided: crash → takeover resumes at the reply
```

```mermaid
stateDiagram-v2
  direction LR
  [*] --> Primary
  Primary --> Secondary: fail / open / no key
  Secondary --> Rules: fail / open / no key / budget
  Primary --> [*]: valid JSON
  Secondary --> [*]: valid JSON
  Rules --> [*]
```

### Domain words (keep these names)

`LlmGateway`, `LlmRequest`, `LlmResult`, `LlmTier`, `LlmFailure`, `AnthropicClient`, `SecondaryClient`, `RuleBasedFallback`, `LlmCallRecorder`, `MessageUnderstanding`, `Understanding`, `Intent`, `Reason`, `LanguageDetector`, `InjectionDetector`, `UnderstandingRules`, `IntentClassifier`, `PolicyFacts`, `ReplyFacts`, `ReplyKind`, `ReplyComposer`, `ReplyGuard`, `ReplyTemplates`, `AgentHandler`, `inbound_event.decision`.

Audit actions: `llm.call`, `message.understood`, `reply.composed`. `decidedBy` values: `model:<model>`, `fallback:rules`.

### Invariants later code must keep

- **U4-I1** Prompts contain only the customer's scope (order ids, items, statuses) and the policy in force: never a phone, a total, or another customer.
- **U4-I2** Model output is used only after it parses and passes the schema check; an order id outside the scope is never used.
- **U4-I3** Every reply sent passes `ReplyGuard` or is a template.
- **U4-I4** Code overrides the model: `BN` by script; the injection flag can be raised by code but never lowered.
- **U4-I5** Every model attempt has an `llm.call` audit row with provider, model, tokens, cost and latency, failures included.
- **U4-I6** No model call runs inside a DB transaction or while the conversation turn is held.
- **U4-I7** A stored decision is never recomputed; a takeover resumes from it.

## 4. Test plan

| Case | Test class | Type | Proves |
|---|---|---|---|
| Tokens → cost (Haiku prices, secondary prices) | `F08ModelPricesTest` | unit | F08 cost |
| Schema check: missing field, extra field, wrong enum, confidence 1.5, id `ord-x` | `F08JsonSchemaCheckTest` | unit | garbage never used (U4-I2) |
| Primary request shape: headers, model, structured output, no temperature; usage parsed | `F08AnthropicClientIT` | integration (WireMock) | F08 |
| Secondary request shape and parsing | `F08SecondaryClientIT` | integration (WireMock) | F08 |
| Primary OK → primary; 500 → secondary; slow → secondary; garbage → secondary; schema mismatch → secondary; both down → empty; no key → skipped; budget → skipped | `F08LlmGatewayIT` | integration (WireMock + PG) | F08 failures; `llm.call` rows with cost (U4-I5) |
| Five failures open the primary breaker; the next call goes straight to the secondary | `F08CircuitBreakerIT` | integration | F08 |
| Bengali script → BN; Banglish markers; English | `F09LanguageDetectorTest` | unit | F09 (e03, e09) |
| Injection phrases in EN / Banglish / Bangla; harmless text not flagged | `F09InjectionDetectorTest` | unit | F09 (e07) |
| Fallback understanding for all 12 lines (table) | `F09RuleBasedFallbackTest` | unit | F09 table |
| Rules: injection overrides; model can't lower the flag; other phone; id outside scope; single-order default; several → needs info; low confidence | `F09UnderstandingRulesTest` | unit | U4-I2, U4-I4, F07 |
| 12 lines through the classifier with WireMock model answers, and with both down | `F09IntentClassifierIT` | integration | F09 table for model and fallback |
| Policy facts: aurora@v2 kurti 10 days, saree 3 days in December, bytekart warranty, greenleaf delivery 2–3 days | `F10PolicyFactsTest` | unit | e03, e10 facts |
| Guard checks 1–6, each pass and fail (`ORD-1033` to the wrong customer, another phone, "2 years", "২ বছর", English reply for BN, "7 days" when facts say 10) | `F10ReplyGuardTest` | unit | F10 (U4-I3) |
| Every kind × language has a template; placeholders filled | `F10ReplyTemplatesTest` | unit | F10 |
| Guard failure → template; both down → template; audit `reply.composed` | `F10ReplyComposerIT` | integration | F10 failures |
| All 12 events end to end (WireMock primary): languages, kinds, no foreign ids, e03 "10", e10 no duration; prompts hold no other customer's data or phone | `F10WebhookAgentIT` | integration | Done-when; U4-I1 |
| Same 12 with both providers down → `fallback:rules`, safe replies | `F10WebhookFallbackIT` | integration | F08, F19 seed |
| A slow model for event A doesn't delay storing or deciding event B of the same conversation | `F06ModelOutsideTurnIT` | integration | U4-I6 |
| Crash after the decision: takeover composes the reply, handler not run again | `F05DecisionResumeIT` | integration | U4-I7 |
| U3 tests still green with the new handler wiring | existing F05/F06/F07 | — | no regression |

## Still open (carried forward)

- No delivery date in the export (U5/U6).
- U8: a separate DB role for the append-only tables.
- U1 formatting (`spotless:check` on committed U1 files).
- U5: `SUPERSEDED`, handover (`conversation.handover_open`), and replacing `REQUEST_RECORDED` with real action results.
- The dev volume holds test events `rt-1` and `rv-1` and a test `aurora@v3`.
