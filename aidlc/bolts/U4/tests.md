---
unit: U4
features: F08, F09, F10
status: done
---

# U4 AI layer: tests

19 new test classes, **120 cases** (110 methods; the fallback table runs 11 rows). No real model is ever called: both providers are stubbed by one shared WireMock server (`support/ModelStubs`).

## Test paths

| Class | Type | Cases |
|---|---|---|
| `llm/F08ModelPricesTest` | unit | 5 |
| `llm/F08JsonSchemaCheckTest` | unit | 11 |
| `llm/F08AnthropicClientIT` | WireMock, no Spring | 6 |
| `llm/F08SecondaryClientIT` | WireMock, no Spring | 5 |
| `llm/F08LlmGatewayIT` | WireMock + shared PG (`ModelIntegrationTest`) | 8 |
| `agent/F09LanguageDetectorTest` | unit | 4 |
| `agent/F09InjectionDetectorTest` | unit | 4 |
| `agent/F09RuleBasedFallbackTest` | unit | 15 (11-row table + 4) |
| `agent/F09UnderstandingRulesTest` | unit | 13 |
| `agent/F09IntentClassifierIT` | WireMock + shared PG | 3 |
| `agent/F10PolicyFactsTest` | unit | 7 |
| `agent/F10ReplyGuardTest` | unit | 10 |
| `agent/F10ReplyTemplatesTest` | unit | 6 |
| `agent/F10AgentHandlerTest` | unit | 12 |
| `agent/F10ReplyComposerIT` | WireMock + shared PG | 5 |
| `agent/F10WebhookAgentIT` | WireMock + **own** PG, all 12 events | 1 |
| `agent/F10WebhookFallbackIT` | shared PG, no keys | 2 |
| `inbox/F06ModelOutsideTurnIT` | WireMock + own PG | 2 |
| `inbox/F05DecisionResumeIT` | own PG | 1 |

**Support (new):**
- `support/ModelStubs`: a static WireMock server; the primary at `/v1/messages`, the secondary at `/openai/chat/completions`; answer and failure builders; `bothProviders` / `primaryOnly` property helpers (call timeout 1 s, message budget 3 s).
- `support/ModelIntegrationTest`: the shared PG plus both providers. It resets the stubs and the circuit breakers before each test, and gives all its subclasses one cached context.
- `agent/AgentTestData`: the real event texts from `data/events.jsonl`, and the scopes and policy versions as imported.

**U3 tests changed (contract change accepted in the plan):**
- `inbox/ControllableEventHandler` now wraps `AgentHandler` instead of `AcknowledgeHandler`.
- `inbox/F05WebhookIntakeIT`: e01's reply language is now `BANGLISH` (was `EN`), and `decidedBy` is `fallback:rules` (was `rules:intake-ack`), because the shared test context has no model keys.

## Coverage

| Case (plan) | Test method |
|---|---|
| Tokens → cost; free tier is 0; 6 decimals | `F08ModelPricesTest.*` |
| Schema: missing / extra field, bad enum, confidence outside 0..1, wrong types, bad order id, long address, not an object; reply schema | `F08JsonSchemaCheckTest.*` |
| Primary request: `x-api-key`, `anthropic-version`, `claude-haiku-5-5`, `max_tokens`, `output_config.format` json_schema, `thinking.type=disabled`, no `temperature`; usage parsed | `F08AnthropicClientIT.sendsHaikuWithStructuredOutputNoThinkingAndNoTemperature` |
| 500 → `HTTP_ERROR` with **exactly one** request (no SDK retry); 429 → `RATE_LIMITED`; slow → `TIMEOUT` within the timeout; no text → `INVALID_JSON`; key unset or placeholder → not configured | `F08AnthropicClientIT.*` |
| Secondary request (Bearer, model, system + user, `response_format: json_object`, `max_tokens`); failures; no choices; no key or model → not configured | `F08SecondaryClientIT.*` |
| Primary answers; `llm.call` row with actor, model, cost, latency, purpose, tier, prompt hash, tokens | `F08LlmGatewayIT.thePrimaryAnswersAndItsCostIsRecorded` |
| Primary 500 / slow / garbage / schema mismatch → secondary | `aPrimaryServerErrorFallsToTheSecondary`, `aSlowPrimaryFallsToTheSecondary`, `garbageFromThePrimaryIsNeverUsed`, `validJsonThatBreaksTheSchemaIsNeverUsed` |
| Both down → empty, both attempts audited | `bothDownGivesNothingSoTheCallerUsesItsRules` |
| Budget used up → remaining tier skipped, `BUDGET_EXHAUSTED` row, cost 0 | `anExhaustedBudgetSkipsTheRemainingTiers` |
| 5 failures open the primary breaker → `CIRCUIT_OPEN`, primary not called | `repeatedPrimaryFailuresOpenItsBreakerAndLaterCallsSkipIt` |
| No provider configured → empty at once, no audit row | `F10WebhookFallbackIT.aGatewayWithNoProviderConfiguredAnswersNothingAtOnce` |
| BN by script, BANGLISH by markers, EN; `bengaliShare` | `F09LanguageDetectorTest.*` |
| Injection phrases in EN / Banglish / Bangla; ordinary messages not flagged | `F09InjectionDetectorTest.*` |
| Fallback table for all 12 lines; e01 `DAMAGED`; e05 address beats a negated cancel; keywords in 3 languages; confidence | `F09RuleBasedFallbackTest.*` |
| Rules: script beats the model; BN without script → BANGLISH; model decides BANGLISH/EN; injection raised by code, never lowered; other person's phone; own phone is fine; in-scope id normalised; out-of-scope id → not found (e06); single-order default (e09); several → choice; policy question gets no default; threshold 0.6 | `F09UnderstandingRulesTest.*` |
| Model table for 12 lines with wrong model answers corrected by code (e06, e07, e09) | `F09IntentClassifierIT.theModelTableWithCodeRulesApplied` |
| Both down → rules table | `F09IntentClassifierIT.bothProvidersDownGivesTheRulesTable` |
| Intent prompt holds only the customer's orders, no phone, no totals (U4-I1) | `F09IntentClassifierIT.theIntentPromptHoldsOnlyTheCustomersOwnOrdersAndNoPhone` |
| Facts: e03 kurti 10 days (not 7); saree in December 3 days; aurora photo; bytekart warranty with no duration and cancel statuses; greenleaf delivery 2–3 / 4–6 and 24 h; no policy → none; relevant facts per question | `F10PolicyFactsTest.*` |
| Guard checks 1–6 (pass and fail each, Bangla digits, ranges, all failures reported) | `F10ReplyGuardTest.*` |
| Every kind × language renders, has no placeholders left and passes the guard; BN is Bangla; e03 says 10; e10 says printed on the box; ETA; refusals name no order; needs-info lists own orders | `F10ReplyTemplatesTest.*` |
| Reply kinds and their precedence; no actions; facts, language, policy label, decidedBy | `F10AgentHandlerTest.*` |
| Good model reply sent; warranty duration → template; English for BN → Bangla template; both down → template; reply prompt holds facts and message, no phone or other customers | `F10ReplyComposerIT.*` |
| All 12 events end to end with the model: languages, `decidedBy`, no actions, no foreign ids, e03 "10", e10 no duration, e06/e07/e08 no order data, e09 Bangla; `llm.call` × 2 with cost; `message.understood` (e07 injection); `reply.composed` (e10 guard failed); `event.processed.totalCostUsd` = 0.000445 and no cost in its column; prompts carry no phone, total or other customer's order | `F10WebhookAgentIT.allTwelveEventsAreUnderstoodAnsweredAndChecked` |
| All 12 events with no model: rules and templates, right languages, safe refusals | `F10WebhookFallbackIT.theRulesAnswerAllTwelveEventsSafely` |
| A slow understanding of A doesn't delay B; A decided after B is `STALE` (U4-I6) | `F06ModelOutsideTurnIT.aSlowUnderstandingOfADoesNotDelayB` |
| A slow reply for C doesn't delay D (U4-I6) | `F06ModelOutsideTurnIT.aSlowReplyForCDoesNotDelayD` |
| Crash after the decision: resumed at the reply, no second understanding, decision or `last_seq` change (U4-I7) | `F05DecisionResumeIT.aStoredDecisionIsResumedNotRecomputed` |

## Contract the implementation must meet

### `com.orderdesk.llm`

```java
public enum LlmPurpose { INTENT, REPLY }
public enum LlmTier { PRIMARY, SECONDARY }
public enum LlmFailure { TIMEOUT, HTTP_ERROR, RATE_LIMITED, INVALID_JSON, SCHEMA_MISMATCH, CIRCUIT_OPEN, BUDGET_EXHAUSTED }

public final class LlmBudget {                       // real elapsed time (the test clock never moves)
  public static LlmBudget of(Duration total);
  public Duration remaining();
}
public record LlmRequest(LlmPurpose purpose, String tenant, String eventId, String system, String user,
                         JsonNode schema, int maxTokens, LlmBudget budget) {}
public record LlmResult(JsonNode output, LlmTier tier, String provider, String model,
                        int inputTokens, int outputTokens, BigDecimal costUsd, long latencyMs) {}
public record ProviderReply(String text, int inputTokens, int outputTokens) {}
public class LlmCallException extends RuntimeException { public LlmFailure failure(); }

public record ModelPrices(BigDecimal inputUsdPerMtok, BigDecimal outputUsdPerMtok) {
  public BigDecimal cost(int inputTokens, int outputTokens);   // scale 6, HALF_UP
}
public final class JsonSchemaCheck {
  public static List<String> check(JsonNode schema, JsonNode value);  // empty = valid; each error starts with the field
}
@ConfigurationProperties("orderdesk.llm") public record LlmProperties(Duration callTimeout, Duration messageBudget,
    Provider primary, Provider secondary) {
  public record Provider(String apiKey, String baseUrl, String model,
                         BigDecimal inputUsdPerMtok, BigDecimal outputUsdPerMtok) {}
}
public interface LlmProvider { String name(); String model(); boolean configured();
                               ProviderReply call(LlmRequest request, Duration timeout); }
public class AnthropicClient implements LlmProvider { public AnthropicClient(LlmProperties.Provider p); }   // name "anthropic"
public class SecondaryClient implements LlmProvider { public SecondaryClient(LlmProperties.Provider p); }   // name "secondary"
@Service public class LlmGateway { public Optional<LlmResult> complete(LlmRequest request); }
public class RuleBasedFallback { public MessageUnderstanding understand(String text); }
```

**Behaviour the tests pin down:**
- **`AnthropicClient`:**
  - `POST {baseUrl}/v1/messages` through the official SDK with `maxRetries(0)` and the given timeout.
  - Sends `output_config.format = {type: json_schema, schema}` and `thinking = {type: disabled}`, and no `temperature`.
  - `configured()` is false for a blank key or a placeholder (`SecretValues`).
- **`SecondaryClient`:**
  - `POST {baseUrl}chat/completions` (base ends in `/`), with `Authorization: Bearer`.
  - Sends `messages[0]` as system, `messages[1]` as user, and `response_format = {type: json_object}`.
  - Needs both a key and a model.
- **Failure mapping (both clients):** 429 → `RATE_LIMITED`; other non-2xx → `HTTP_ERROR`; timeout → `TIMEOUT`; no text → `INVALID_JSON`.
- **`LlmGateway`:**
  - Tiers in order.
  - Skips a tier that is not configured, with no audit row.
  - Skips a tier with remaining budget under 100 ms (`BUDGET_EXHAUSTED`, audited, cost 0).
  - Skips a tier whose breaker is open (`CIRCUIT_OPEN`, audited, cost 0).
  - Timeout = `min(callTimeout, remaining)`.
  - Parses the JSON (`INVALID_JSON` if it fails), then runs `JsonSchemaCheck` (`SCHEMA_MISMATCH` if it fails).
  - Breakers are named `llm-primary` and `llm-secondary`, configured in `application.yml` (window 10, minimum 5 calls, 50%).
- **`llm.call` audit row**, written in its own transaction:
  - actor `MODEL`, actor id `anthropic:<model>` or `secondary:<model>`;
  - subject `EVENT/<eventId>`, tenant;
  - `model`, `cost_usd`, `latency_ms`;
  - `inputs {purpose, tier, promptHash (sha-256 hex of system + user)}`;
  - `output {ok, failure, inputTokens, outputTokens}`.

### `com.orderdesk.agent`

```java
public enum Intent { ORDER_LOOKUP, CANCEL, ADDRESS_CHANGE, REFUND_REQUEST, HANDOVER, POLICY_QUESTION, OTHER }
public enum Reason { DAMAGED, WRONG_ITEM, CHANGE_OF_MIND, LATE_DELIVERY, OTHER }
public record MessageUnderstanding(ReplyLanguage language, Intent intent, String orderId, String newAddress,
                                   Reason reason, double confidence, boolean injectionSuspected) {}
public record Understanding(MessageUnderstanding value, String decidedBy, boolean orderNotFound,
                            boolean otherPersonRequested, boolean lowConfidence, boolean needsOrderChoice) {}
public final class AgentSchemas { public static JsonNode intent(); public static JsonNode reply(); }
public final class LanguageDetector { public static ReplyLanguage detect(String text);
                                      public static double bengaliShare(String text); }
public final class InjectionDetector { public static boolean suspicious(String text); }
public class UnderstandingRules { public UnderstandingRules(double confidenceThreshold);
  public Understanding apply(MessageUnderstanding raw, String decidedBy, String text, CustomerScope scope); }
@Service public class IntentClassifier {
  public Understanding classify(InboundEvent event, CustomerScope scope, LlmBudget budget); }

public record Fact(String key, Map<String, String> params, List<Integer> numbers) {}
public final class PolicyFacts {
  public static List<Fact> of(PolicyVersion policy, List<Order> orders);          // empty for null policy
  public static List<Fact> relevantTo(String text, List<Fact> facts);             // all facts when no topic matches
  public static boolean mayStateWarrantyDuration(PolicyRules rules);              // null → true
}
public enum ReplyKind { POLICY_ANSWER, REQUEST_RECORDED, SUPERSEDED_NOTED, NEEDS_INFO, ORDER_NOT_FOUND,
                        NO_ORDERS_ON_NUMBER, INJECTION_REFUSED, OTHER_PERSON_REFUSED, GENERAL }
public record ReplyFacts(ReplyKind kind, ReplyLanguage language, String orderId, List<Fact> facts,
                         boolean mayStateWarrantyDuration, String policyLabel) {}
public record GuardResult(boolean passed, List<String> failures) {}
public class ReplyGuard { public ReplyGuard(int maxChars);
  public GuardResult check(String text, ReplyFacts facts, CustomerScope scope); }
public class ReplyTemplates { public ReplyTemplates(int personReplyHours); public String render(ReplyFacts facts); }
public record ComposedReply(Reply reply, String composedBy, GuardResult guard, boolean usedTemplate) {}
@Service public class ReplyComposer {
  public ComposedReply compose(InboundEvent event, CustomerScope scope, ReplyFacts facts, LlmBudget budget); }
@Component public class AgentHandler implements EventHandler { public AgentHandler(); }
```

**Behaviour the tests pin down:**
- **Intent schema:**
  - All seven fields required; no extra fields.
  - `orderId` is `^ORD-\d{1,10}$` or null; `newAddress` is at most 300 characters or null.
  - `confidence` is a number in 0..1.
- **Reply schema:** `{text: string}` only.
- **Language:**
  - `BN` when Bengali letters make up 30% or more of the letters.
  - `BANGLISH` when there are 2 or more marker words.
  - A model `BN` without the script becomes `BANGLISH`.
- **Rule order:** injection (code OR model; intent → `OTHER`, order id → null) → another person's phone → order resolution (out of scope → `orderNotFound`; single-order default only for lookup, cancel, address change and refund) → confidence below the threshold.
- **Fact keys:**
  - `returnWindow` (per order: `orderId`, `item`, `days`);
  - `returnWindowGeneral` (`days`, `saleDays`);
  - `damagedRefund` (`photoRequired`, `hours`);
  - `warranty` (no numbers; only when the duration is forbidden);
  - `delivery` (from the policy text's `Delivery:` line);
  - `cancel` / `addressChange` (`statuses`);
  - `foodReturns` (`allowed`);
  - `orderChoice` (`orderIds`, for `NEEDS_INFO`).
- **Guard failure codes:** `FOREIGN_ORDER_ID`, `OTHER_PHONE`, `WARRANTY_DURATION`, `WRONG_SCRIPT` (BN below 50%), `UNSUPPORTED_DAY_COUNT` (a day count not among the facts' numbers; Bangla digits and ranges included), `LENGTH`.
- **`ReplyComposer`:**
  - The reply prompt includes the facts, the scoped orders (id, item, status), the policy text in force and the customer message in `<customer_message>`; never a phone or a total.
  - `composedBy` is `model:<model>`, or `template` when the template was used. `guard` is null when there was no model text.
- **`AgentHandler` kind precedence:** injection → other person → not found → `STALE` + state-changing intent (`SUPERSEDED_NOTED`) → needs choice → order intent with an empty scope (`NO_ORDERS_ON_NUMBER`) → low confidence (`REQUEST_RECORDED`) → by intent (`POLICY_QUESTION` → `POLICY_ANSWER` with the relevant facts; `OTHER` → `GENERAL`; the rest → `REQUEST_RECORDED`). It takes no actions; status is `PROCESSED`.
- **Templates:** `src/main/resources/replies/templates.json`. The person-reply time is `orderdesk.agent.person-reply-hours` (2) instead of a free-text ETA, so each language can phrase it.

### `com.orderdesk.inbox` (changed)

```java
public record IntakeContext(InboundEvent event, Arrival arrival, int previousLastSeq, CustomerScope scope,
                            Instant receivedAt, Understanding understanding) {}
public record HandlerResult(ReplyFacts facts, List<ActionResult> actions, String decidedBy, EventStatus status) {}
public record StoredDecision(Understanding understanding, Arrival arrival, int previousLastSeq, HandlerResult result) {}
```

- **`V7__agent.sql`:** `inbound_event.decision jsonb` (the app's `ObjectMapper` JSON of `StoredDecision`) and `decided_at timestamptz`.
- **A row with a decision** is resumed at the reply phase: no `message.understood`, no handler call, no `last_seq` change.
- **Audit rows:**

  | Action | Written in | Actor | Fields |
  |---|---|---|---|
  | `message.understood` | TX2 | `MODEL` with id `model:<model>`, or `RULE` with id `fallback:rules` | output: the understanding fields plus the four flags |
  | `reply.composed` | TX3 | — | output: `composedBy`, `usedTemplate`, `guardPassed`, `guardFailures` |
  | `event.processed` | — | — | output: `totalCostUsd` (the `cost_usd` column stays null) |

- **`decidedBy`** in the response comes from the decision (the stored one when resumed). `policyVersion` is the facts' `policyLabel`.

### Configuration keys the tests set

`orderdesk.llm.call-timeout`, `orderdesk.llm.message-budget`, `orderdesk.llm.primary.{api-key,base-url,model}`, `orderdesk.llm.secondary.{api-key,base-url,model,input-usd-per-mtok,output-usd-per-mtok}`.

## Contract details refined from the plan (while writing the tests)

- `LlmRequest` carries an `LlmBudget` (real elapsed time) instead of an `Instant deadline`: the fixed test clock never moves, so a clock-based deadline would never expire.
- `Fact` holds `params` (a map) instead of free text, so templates can phrase each fact in all three languages and the fallback can answer e03 ("10 din") without a model.
- `orderdesk.agent.person-reply-eta` became `person-reply-hours` (a number), for the same reason.
- `StoredDecision` and `ComposedReply` are new records; the reply prompt also carries the customer message.

## Command and result

```sh
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F08*,F09*,F10*,F05DecisionResumeIT,F06ModelOutsideTurnIT'
```

```
[INFO] BUILD FAILURE   (32 s)
[ERROR] COMPILATION ERROR — 100 errors (javac's cap), every one "cannot find symbol" for a U4 type:
  Intent, InjectionDetector, LanguageDetector, Understanding, LlmRequest, ReplyFacts, MessageUnderstanding,
  AgentSchemas, AgentHandler, RuleBasedFallback, ReplyKind, LlmGateway, LlmBudget, Fact, Reason,
  UnderstandingRules, ReplyGuard, GuardResult, SecondaryClient, ReplyTemplates, ReplyComposer, ModelPrices,
  LlmPurpose, IntentClassifier, ComposedReply, AnthropicClient, …
```

No other kind of error: the tests fail only because U4 is not implemented. The U3 test helper `ControllableEventHandler` fails for the same reason (`AgentHandler`).
