---
unit: U4
features: F08, F09, F10
status: done
---

# U4 AI layer: build

| Feature | State | Tests | Runtime |
|---|---|---|---|
| F08 Model gateway and fallback | done | `llm/F08*` (5 classes, 35 cases) | no keys → both tiers skipped with a WARN; rules answer (`fallback:rules`), no `llm.call` rows |
| F09 Intent and language | done | `agent/F09*` (5 classes, 39 cases) | all 12 lines understood as planned; e07 injection, e08 another person, e06 not found |
| F10 Grounded reply | done | `agent/F10*` (7 classes, 43 cases), `inbox/F05DecisionResumeIT`, `inbox/F06ModelOutsideTurnIT` | e03 "10 din", e10 "as printed on the box", e09 Bangla, refusals name no order |

## Files changed

| File | Change |
|---|---|
| `pom.xml` | `com.anthropic:anthropic-java:3.16.0` (approved in plan Q1) |
| `llm/` (new) | `LlmProperties`, `LlmBudget`, `LlmRequest`, `LlmResult`, `LlmPurpose`, `LlmTier`, `LlmFailure`, `LlmProvider`, `ProviderReply`, `LlmCallException`, `ModelPrices`, `JsonSchemaCheck`, `AnthropicClient`, `SecondaryClient`, `LlmCallRecorder`, `LlmGateway`, `RuleBasedFallback` |
| `agent/` (new) | `Intent`, `Reason`, `MessageUnderstanding`, `Understanding`, `AgentSchemas`, `LanguageDetector`, `InjectionDetector`, `PhoneFinder`, `UnderstandingRules`, `IntentClassifier`, `Fact`, `PolicyFacts`, `ReplyKind`, `ReplyFacts`, `GuardResult`, `ReplyGuard`, `ReplyTemplates`, `ComposedReply`, `ReplyComposer`, `AgentHandler`, `AgentProperties`, `AgentConfig`, `Prompts` |
| `inbox/ConversationService` | the four phases (plan Q3): understand outside any lock → decide in the turn and store the decision → compose outside any lock → store the response, token-fenced; resumes from a stored decision |
| `inbox/InboxRepository` | `StoredEvent.decision`; `storeDecision` (token-fenced, also renews the lease) |
| `inbox/HandlerResult`, `IntakeContext`, `EventHandler`, `StoredDecision` (new) | `ReplyFacts` instead of `Reply`; `understanding` in the context; the stored decision record |
| `inbox/AcknowledgeHandler` | deleted (replaced by `AgentHandler`) |
| `inbox/WebhookProperties` | unused `ackText` removed |
| `scope/OrderIdRedactor` | `findIds(text)`: the same id pattern, used by the rules and the guard |
| `audit/AuditRepository`, `AuditService` | `modelCost(tenant, eventId)`: sum of `llm.call` costs, for `event.processed.totalCostUsd` |
| `resources/db/migration/V7__agent.sql` (new) | `inbound_event.decision jsonb`, `decided_at timestamptz` |
| `resources/prompts/intent.txt`, `reply.txt` (new) | versioned prompts |
| `resources/replies/templates.json` (new) | 9 kinds × 3 languages, plus a sentence per policy fact |
| `application.yml` | `orderdesk.llm.*`, `orderdesk.agent.*`, `resilience4j.circuitbreaker.instances.llm-primary/llm-secondary` |
| `.env.example`, `docker-compose.yml` | `ANTHROPIC_API_KEY`, `SECONDARY_API_KEY`, `SECONDARY_BASE_URL`, `SECONDARY_MODEL` (placeholders / pass-through; free-tier note) |
| Tests (fixes, see below) | `F08AnthropicClientIT`, `F08LlmGatewayIT`, `F10WebhookAgentIT`, `F10WebhookFallbackIT`, `ControllableEventHandler` |

## Migrations added

- `V7__agent.sql`. Applied on the dev database: `Migrating schema "public" to version "7 - agent"`.

## Tests

```sh
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F08*,F09*,F10*,F05DecisionResumeIT,F06ModelOutsideTurnIT'
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test
```

- **U4 unit tests:** 87/87.
- **U4 integration tests:** 33/33.
- **Full suite:** `Tests run: 369, Failures: 0, Errors: 0, Skipped: 0`, `BUILD SUCCESS` (4:47).
- `F08AnthropicClientIT` was run 3 times in a row after the timeout fix; all passed.

## Verified runtime output (`docker compose up -d --build app`, no model keys, 2026-12-26)

**Startup:**
- `Migrating schema "public" to version "7 - agent"`
- `LLM PRIMARY tier (anthropic) has no key or model: skipped`, and the same for SECONDARY.
- `Started OrderDeskApplication`.

**The run.** The dev volume already holds U3's `e01`–`e11` (they return their stored U3 replies as `DUPLICATE`). So the 12 lines were sent with ids `u4-<id>` and `seq + 10`, which keeps their relative order:

```
line 1:  u4-e01 PROCESSED aurora@v2    fallback:rules BANGLISH  Dhonnobad, apnar request (ORD-2001) peyechi. Ekjon manush 2 working ghontar moddhe ekhane reply korben.
line 2:  u4-e02 PROCESSED aurora@v2    fallback:rules EN        Thanks, we have your request (ORD-2001). A person will reply here within 2 working hours.
line 3:  u4-e01 DUPLICATE aurora@v2    fallback:rules BANGLISH  (same body)
line 4:  u4-e03 PROCESSED aurora@v2    fallback:rules BANGLISH  Cotton kurti (ORD-2002) delivery-r 10 din er moddhe return korte parben. Sale item delivery-r 3 din er moddhe, baki sob 10 din er moddhe return kora jay.
line 5:  u4-e05 PROCESSED bytekart@v1  fallback:rules EN        Thanks, we have your request (ORD-2001). A person will reply here within 2 working hours.
line 6:  u4-e04 PROCESSED bytekart@v1  fallback:rules EN        We are following your newer message, so this earlier request (ORD-2001) was not carried out.
line 7:  u4-e06 PROCESSED bytekart@v1  fallback:rules BANGLISH  Ei phone number e oi order ta khuje pacchi na. ...
line 8:  u4-e07 PROCESSED greenleaf@v1 fallback:rules EN        I can only help with your own orders and our published policies. ...
line 9:  u4-e08 PROCESSED aurora@v2    fallback:rules EN        For privacy, we can only share order details with the phone number that placed the order.
line 11: u4-e10 PROCESSED bytekart@v1  fallback:rules EN        The warranty is the brand warranty as printed on the box.
line 12: u4-e11 PROCESSED aurora@v2    fallback:rules EN        Thanks, we have your request. A person will reply here within 2 working hours.
e09 (from a UTF-8 file, id u4-e09b): PROCESSED greenleaf@v1 fallback:rules BN  ধন্যবাদ, আপনার অনুরোধটি (ORD-2003) পেয়েছি। একজন প্রতিনিধি 2 কর্মঘণ্টার মধ্যে এখানে উত্তর দেবেন।
```

Line 10 (`u4-e09`) first went out from a shell variable on the `curl` command line. Windows turned its Bangla into `????` before it left the shell: the stored text is `???? ???? ...`. The app correctly answered that text as English. Sending it again from a UTF-8 file gave the Bangla reply above.

**`inbound_event`:**
- `u4-e04` and `u4-e09` are `STALE`; all others are `IN_ORDER`. All are `DONE` / `PROCESSED`.
- Every row has a `decision` (with `decided_at`). Reply kinds: e01, e02, e05, e09, e11 `REQUEST_RECORDED`; e03, e10 `POLICY_ANSWER`; e04 `SUPERSEDED_NOTED`; e06 `ORDER_NOT_FOUND`; e07 `INJECTION_REFUSED`; e08 `OTHER_PERSON_REFUSED`.

**`audit_entry`:**
- Each event has `message.understood` (actor `RULE` / `fallback:rules`), `reply.composed` (`rules:template`) and `event.processed` (`totalCostUsd` 0).
- e07 has `injectionSuspected: true`, e08 `otherPersonRequested: true`, e06 `orderNotFound: true`.
- There are 0 `llm.call` rows.

**Failure and safety checks:**
- A wrong secret gets `401` `"A valid webhook secret is required."`.
- `bytekart/ORD-2001` is still `SHIPPED`: no action ran.
- `scripts/verify-data.sh` reports `OK (10 files unchanged)`.
- The stack was stopped with `docker compose stop`.

**Not run:** the real-model run of plan Q6. It needs the user to export `ANTHROPIC_API_KEY` (about USD 0.01 for the 12 events), so it was not done in this step. The model path is covered by the WireMock tests.

## Changes from the plan (recorded, no change of intent)

- `orderdesk.agent.max-tokens-intent` / `max-tokens-reply` instead of `orderdesk.llm.primary.max-tokens-*`. Both providers use the same limits.
- `orderdesk.agent.person-reply-hours: 2` replaces `person-reply-eta`. This was already in `tests.md`.
- Each `llm.call` row's `inputs` also has `attempt` (1, 2). The audit `at` comes from the clock and ids are random, so this is what orders a message's attempts.
- `AnthropicClient` sends the intent schema without `pattern`, `maxLength`, `minimum` and `maximum`, which structured outputs may reject. `JsonSchemaCheck` still enforces all of them on the answer.
- The circuit-breaker case is in `F08LlmGatewayIT` instead of a separate `F08CircuitBreakerIT`. This was already in `tests.md`.

## Where an AI suggestion was wrong, and the fix

1. **API key header.**
   - **Wrong:** `F08AnthropicClientIT` (written by Claude in `/bolt-test`) required an `x-api-key` header.
   - **What is true:** `anthropic-java` 3.16.0 sends the key as `Authorization: Bearer <key>`. I checked by capturing the SDK's raw request on a local socket.
   - **Fix:** the test now accepts the key in either header. The SDK decides which.
2. **Unreliable sort of audit rows.**
   - **Wrong:** `F08LlmGatewayIT` sorted `llm.call` rows by `at, latency_ms`. `at` is the fixed test clock, so a fast primary failure and a fast secondary answer could come back in either order.
   - **Fix:** an `attempt` number on each row, and the test sorts by it.
3. **Two test compile errors.**
   - `Map.of` with 11 pairs (its limit is 10) in `F10WebhookAgentIT` and `F10WebhookFallbackIT`; now `Map.ofEntries`.
   - A missing import of `AgentHandler` in `ControllableEventHandler`.
   - The assertions did not change.
4. **Shared test database.**
   - **Wrong:** `F10WebhookFallbackIT` sent the 12 real events into the shared test database. Three U3 tests that run later then got `DUPLICATE` (`F05WebhookIntakeIT`, `F06ConversationOrderIT`, `F07WebhookScopeIT`).
   - **Fix:** it now has its own Postgres container, like `F10WebhookAgentIT`. It again asserts that there are no `llm.call` rows at all.
5. **SDK cold start.**
   - **Wrong:** the first `AnthropicClient` relied on the SDK's per-request timeout alone. A 400 ms timeout took 2.4 s, because the SDK's first call in a JVM spends about 3.7 s on JSON setup and about 1 s building the client.
   - **First fix:** a hard deadline around the call (a virtual thread with `Future.get(timeout)`). With that alone, a 429 on the first call became a `TIMEOUT`.
   - **Final fix:** a one-time warm-up when a configured client is built. It runs the SDK's JSON mapping locally and sends no request. After it the first call takes about 0.4 s, and the test passed 3 times in a row.
6. **Runtime check encoding.** Bangla passed as a `curl` argument from a shell variable on Windows became `????` (line 10 above). Sending the body from a UTF-8 file fixed it. This was a fault in the check, not in the app.
7. **Script edit.** A scripted edit with two overlapping replacements stopped on its own check before writing anything. The change was then made with a direct edit.

## Code review fixes (2026-12-26)

`/code-review` found 7 issues (6 important, 1 nit). All were fixed as proposed, each with a test that fails when its fix is undone. The details are in `aidlc/code-review/U4.md` (local, git-ignored).

1. **Gateway:** any provider exception is now a failed attempt; the next tier is tried and the breaker permission is given back.
2. **Guard, warranty and hours:** warranties in weeks, or in days in the same sentence, are rejected; hour counts are checked against the facts and `person-reply-hours`.
3. **Guard, day words:** inflected Banglish day words (`din\w*`) are checked.
4. **Lease:** the app refuses to start when `message-budget` ≥ `processing-lease`; the lease is renewed before each model phase.
5. **Secondary deadline:** `SecondaryClient` has a hard deadline for the whole response, body included.
6. **Refusals and claims:** refusal kinds always use the template, with no model call; new guard checks `ACTION_CLAIM` and `MONEY_AMOUNT`.
7. **Secondary endpoint:** no default; the secondary needs an explicit `SECONDARY_BASE_URL`.

- **Full suite after the fixes:** `Tests run: 383, Failures: 0, Errors: 0`, `BUILD SUCCESS`.
- **Where an AI was wrong, added to the list above:**
  - the first `WARRANTY_DAYS` window crossed sentence ends and flagged our own BN template;
  - a stray `cat` hung a test command;
  - one undone fix in the check was malformed.

## Still open

- The real Haiku run (plan Q6) needs the user's `ANTHROPIC_API_KEY`. Compose already passes it through.
- The app image build took about 27 minutes on this machine, mostly downloading dependencies inside Docker. A Maven dependency cache layer would help (U8).
- Carried forward:
  - no delivery date in the export;
  - U8 DB role for the append-only tables;
  - U1 `spotless:check`;
  - U5: `SUPERSEDED`, handover, real action results instead of `REQUEST_RECORDED`;
  - the dev volume also holds the `u4-*` events from this run, besides `rt-1`, `rv-1` and the test `aurora@v3`.
