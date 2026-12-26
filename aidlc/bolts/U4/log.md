---
unit: U4
name: AI layer
features: F08, F09, F10
status: done
finished: 2026-12-26
---

# U4 AI layer: log

## Feature status (final test run, 2026-12-26)

| Feature | Test classes | Tests passing | Runtime verified |
|---|---|---|---|
| F08 Model gateway and fallback | `F08ModelPricesTest`, `F08JsonSchemaCheckTest`, `F08GatewayUnexpectedErrorTest`, `F08AnthropicClientIT`, `F08SecondaryClientIT`, `F08LlmGatewayIT` | 39/39 | fallback path (no keys) yes; real Haiku not run |
| F09 Intent and language | `F09LanguageDetectorTest`, `F09InjectionDetectorTest`, `F09RuleBasedFallbackTest`, `F09UnderstandingRulesTest`, `F09IntentClassifierIT` | 39/39 | yes |
| F10 Grounded reply | `F10PolicyFactsTest`, `F10ReplyGuardTest`, `F10ReplyGuardReviewTest`, `F10ReplyTemplatesTest`, `F10AgentHandlerTest`, `F10ReplyComposerIT`, `F10WebhookAgentIT`, `F10WebhookFallbackIT` | 51/51 | yes |
| Pipeline (Q3) | `inbox/F05DecisionResumeIT`, `inbox/F05LeaseBudgetTest`, `inbox/F06ModelOutsideTurnIT` | 5/5 | yes |

- **Whole suite (U1 to U4):** 383/383 (`./mvnw -B test`, 2:59).
- `scripts/verify-data.sh`: OK (10 files unchanged).

## Unit

- **U4 AI layer:** F08 Model gateway and fallback, F09 Intent and language, F10 Grounded reply.
- **Done when:** messages are understood and answered in the customer's language, with provider fallback and checked output.

## Accepted decisions

Answers to the plan's open questions (2026-12-26: "Haiku primary and Gemini free secondary, accept the other proposals"):

1. **Anthropic client:**
   - The official `anthropic-java` SDK 3.16.0, approved for `pom.xml`.
   - `maxRetries(0)`, a 6 s call timeout and thinking disabled.
2. **Secondary provider:**
   - Any OpenAI-compatible chat-completions endpoint over `java.net.http`, in JSON mode. The demo uses Gemini Flash on Google's free tier, with prices 0.
   - Free-tier prompts may be used by Google: only for invented data.
   - **Changed in code review (#7):** there is no default endpoint. The secondary is used only when key, model and `SECONDARY_BASE_URL` are all set.
3. **Where model calls run:** four phases.
   1. Understand, outside any lock.
   2. Decide in code within the turn, and store `inbound_event.decision`.
   3. Compose and check the reply, outside any lock.
   4. Store the response (token-fenced).
   - A crash after phase 2 resumes from the stored decision.
   - **Added in code review (#4):** the lease is renewed before phases 1 and 3, and the app refuses to start when `message-budget` ≥ `processing-lease`.
4. **No actions in U4.** Action intents get `REQUEST_RECORDED` until U5/U6.
5. **Day-count check (check 5) is on.** Any day count in a reply must be in the facts.
6. **Real model calls outside tests:** only if the user exports `ANTHROPIC_API_KEY` in their shell. Haiku costs about USD 0.0005 per message. Not run in this unit.
7. **Low-confidence threshold:** 0.6 (`orderdesk.agent.confidence-threshold`).
8. **Per-message model budget:** 12 s; each call gets min(6 s, remaining). When it runs out, the rules and templates answer.

Also accepted in the plan:
- Proposal 3 renamed U3's `AcknowledgeHandler` to `AgentHandler`.
- Proposal 4: the handler returns `ReplyFacts`, not a finished reply. The wording is written afterwards.

## Domain words to keep

- **Tables:** `inbound_event.decision jsonb` and `inbound_event.decided_at timestamptz` (`V7__agent.sql`).
- **Audit actions:** `llm.call` (actor `MODEL`), `message.understood`, `reply.composed`, and `event.processed` with `totalCostUsd`.
- **llm package:**
  - `LlmGateway`, `LlmProvider`, `AnthropicClient`, `SecondaryClient`, `LlmCallRecorder`, `RuleBasedFallback`, `JsonSchemaCheck`, `ModelPrices`.
  - `LlmProperties`, `LlmBudget`, `LlmRequest`, `LlmResult`, `ProviderReply`, `LlmCallException`.
  - **Enums:** `LlmPurpose {INTENT, REPLY}`, `LlmTier {PRIMARY, SECONDARY}`, `LlmFailure {TIMEOUT, HTTP_ERROR, RATE_LIMITED, INVALID_JSON, SCHEMA_MISMATCH, CIRCUIT_OPEN, BUDGET_EXHAUSTED}`.
- **agent package, understanding:**
  - `IntentClassifier`, `UnderstandingRules`, `LanguageDetector`, `InjectionDetector`, `AgentSchemas`, `Prompts`.
  - `MessageUnderstanding`, `Understanding`.
  - **Enums:** `Intent` and `Reason`.
- **agent package, reply:**
  - `ReplyComposer`, `ReplyGuard`, `ReplyTemplates`, `PolicyFacts`, `AgentHandler`.
  - `ReplyFacts`, `Fact`, `GuardResult`, `ComposedReply`.
  - **Enum:** `ReplyKind` (`REQUEST_RECORDED`, `POLICY_ANSWER`, `SUPERSEDED_NOTED`, `NEEDS_INFO`, `NO_ORDERS_ON_NUMBER`, `ORDER_NOT_FOUND`, `INJECTION_REFUSED`, `OTHER_PERSON_REFUSED`, `GENERAL`), with `refusal()`.
- **inbox package:** `HandlerResult(ReplyFacts facts, actions, decidedBy, status)`, `StoredDecision`, `IntakeContext.understanding`, `InboxRepository.storeDecision`.
- **Guard failure codes:** `LENGTH`, `FOREIGN_ORDER_ID`, `OTHER_PHONE`, `WARRANTY_DURATION`, `WRONG_SCRIPT`, `UNSUPPORTED_DAY_COUNT`, `UNSUPPORTED_HOUR_COUNT`, `ACTION_CLAIM`, `MONEY_AMOUNT`.
- **`decidedBy` / `composedBy` values:** `model:<model>`, `fallback:rules`, `template`, `rules:template`.
- **Config:**
  - `orderdesk.llm.{call-timeout, message-budget, primary.*, secondary.*}`
  - `orderdesk.agent.{confidence-threshold, reply-max-chars, person-reply-hours, max-tokens-intent, max-tokens-reply}`
  - `resilience4j.circuitbreaker.instances.{llm-primary, llm-secondary}`
- **Environment variables:** `ANTHROPIC_API_KEY`, `ANTHROPIC_BASE_URL`, `SECONDARY_API_KEY`, `SECONDARY_BASE_URL`, `SECONDARY_MODEL`, `SECONDARY_INPUT_USD_PER_MTOK`, `SECONDARY_OUTPUT_USD_PER_MTOK`.
- **Resources:** `prompts/intent.txt`, `prompts/reply.txt`, `replies/templates.json`.

## Tests

- **Command:**
  - `JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test` (all);
  - `-Dtest='F08*,F09*,F10*,F05DecisionResumeIT,F05LeaseBudgetTest,F06ModelOutsideTurnIT'` (U4).
- **U4:** 134 tests (39 F08, 39 F09, 51 F10, 5 pipeline). Model providers are stubbed with WireMock (`support/ModelStubs`, `support/ModelIntegrationTest`); no real model is called in tests.
- **Whole suite:** 383/383.

## Files changed

The full table is in `build.md`. In short:
- `pom.xml` (anthropic-java)
- the new `llm/` and `agent/` packages
- `inbox/ConversationService` (four phases), `InboxRepository`, `HandlerResult`, `IntakeContext`, `EventHandler`, `StoredDecision`, `WebhookProperties`
- `AcknowledgeHandler` deleted
- `scope/OrderIdRedactor.findIds`, `audit` `modelCost`
- `application.yml`, `.env.example`, `docker-compose.yml`
- the prompts and templates
- `.gitignore` (`aidlc/code-review/`)

**Migration added:** `V7__agent.sql`.

## Code-review findings and what was done

`/code-review` on 2026-12-26 found 7 issues. The user chose "fix all findings with the proposed fix". Each fix has a test, and each test was checked to fail with its fix undone. The details are in `aidlc/code-review/U4.md` (local, git-ignored).

| # | Finding | Done |
|---|---|---|
| 1 | Only `LlmCallException` was caught, so other provider errors skipped the fallback and could leave the breaker stuck | fixed: any `RuntimeException` is a failed attempt (`F08GatewayUnexpectedErrorTest`) |
| 2 | A warranty in weeks, or in days matching the return window, passed; hours were unchecked | fixed: weeks, warranty-days in the same sentence, `UNSUPPORTED_HOUR_COUNT` (`F10ReplyGuardReviewTest`) |
| 3 | `din\b` missed "diner"/"dine" | fixed: `din\w*` (`F10ReplyGuardReviewTest`) |
| 4 | Model phases rely on the lease alone, and the budget was not tied to the lease | fixed: lease renewed before each phase; start-up check budget < lease (`F05LeaseBudgetTest`) |
| 5 | `SecondaryClient` had no deadline for the response body | fixed: `sendAsync().get(timeout)` (`F08SecondaryClientIT`) |
| 6 | The model worded refusals, and nothing caught action claims or amounts | fixed: refusals always use the template; `ACTION_CLAIM` and `MONEY_AMOUNT` checks (`F10ReplyComposerIT`, `F10ReplyGuardReviewTest`) |
| 7 (nit) | The secondary defaulted to Gemini's free tier | fixed: no default endpoint (`F08SecondaryClientIT`) |

## Where an AI tool was wrong (for `docs/ai-usage.md` and the README)

**In build (from `build.md`):**
1. **API key header.** A test written by Claude expected the `x-api-key` header. SDK 3.16 sends `Authorization: Bearer`, which I confirmed by capturing a real request on a local socket. The test now accepts either.
2. **Row order in a test.** `llm.call` rows were sorted by `at, latency_ms`, but `at` is a fixed test clock. Each row now carries an `attempt` number, and the test sorts by it.
3. **Compile errors in tests.** `Map.of` was used with more than 10 pairs, and an import was missing.
4. **Shared test database.** `F10WebhookFallbackIT` sent the real events into the shared test database and broke three U3 tests. It now has its own container.
5. **SDK cold start.** The SDK spends about 4–5 s on its first call, which broke short timeouts. Fixed with a hard deadline plus a one-time local warm-up.
6. **Runtime check.** Bangla text passed on a Windows command line arrived as `????`. Sending the body from a UTF-8 file fixed it.
7. **Script edit.** A scripted edit with overlapping replacements stopped before writing anything, and was redone.

**Found by the code review** (all in code Claude wrote): findings 1–7 above. The most serious was #6: a refused prompt injection could still produce a model reply claiming that a refund had been approved.

**While fixing the review findings:**
- The first warranty-days check crossed sentence ends and flagged one of our own BN templates.
- A stray `cat` in a command made a test run hang.
- One of the edits that undid a fix (to show its test fails) was malformed, and was redone.

## Still open

- **Real Haiku run (plan Q6):** needs the user's `ANTHROPIC_API_KEY`. Compose passes it through, and it costs about USD 0.01 for the 12 events.
- **README (U8):** must say that the Gemini free tier is only for invented data.
- **Image build time:** the app image took about 27 minutes to build, mostly downloading dependencies inside Docker. A Maven cache layer would help (U8).
- **Carried forward:**
  - no delivery date in the export (U5/U6);
  - U8: a separate DB role for the append-only tables;
  - U1 `spotless:check`;
  - U5: `SUPERSEDED`, handover, and real action results replacing `REQUEST_RECORDED`. `ACTION_CLAIM` must then allow claims that match an action result in the facts.
- **Dev volume:** besides `rt-1`, `rv-1` and the test `aurora@v3`, it now also holds the `u4-*` events from the runtime check.
