---
unit: U3
features: F05, F06, F07
status: done
---

# U3 Safe intake: tests

The tests are written first, from the accepted `plan.md`. They fail because the U3 production classes do not exist yet.

## Test support changes

- `support/Containers.WEBHOOK_SECRET` (`test-webhook-secret`); `support/IntegrationTest` sets `orderdesk.webhook.secret` and has `postWebhook(body)`.
- `support/Webhook`: `eventLine(n)` returns line `n` of `data/events.jsonl` exactly as in the file; `post(http, body[, secret])`.
- `inbox/ControllableEventHandler` (test only): a `@Primary` `EventHandler` (import `ControllableEventHandler.Config`) that records each `IntakeContext`, counts calls, can sleep or throw, and tracks concurrent runs overall and per conversation. It delegates the reply to the real `AcknowledgeHandler`.

## Test files

| Path (under `src/test/java/com/orderdesk/`) | Kind | Methods | Plan cases | Database |
|---|---|---|---|---|
| `inbox/F05InboundEventParserTest.java` | unit (parameterised) | 7 | 1, 2 | none |
| `inbox/F05WebhookSecretFilterTest.java` | unit (parameterised) | 4 | 3 | none |
| `inbox/F05WebhookIntakeIT.java` | integration | 5 | 4, 5, 6, 21 | shared |
| `inbox/F05ConcurrentDuplicateIT.java` | integration, real concurrency | 2 | 7, 8 | own container |
| `inbox/F05LeaseTakeoverIT.java` | integration | 2 | 9 | own container |
| `inbox/F05SafeFailureIT.java` | integration | 1 | 10 | own container |
| `inbox/F06ArrivalTest.java` | unit (parameterised) | 1 | 11 | none |
| `inbox/F06ConversationOrderIT.java` | integration, events.jsonl order | 1 | 12, 13, 15 | shared |
| `inbox/F06ConversationLockIT.java` | integration, real concurrency | 1 | 14 | own container |
| `scope/F07CustomerScopeTest.java` | unit | 4 | 17 | none |
| `scope/F07OrderIdRedactorTest.java` | unit | 4 | 18 | none |
| `scope/F07ScopeArchTest.java` | unit (ArchUnit) | 2 | 19 | none |
| `scope/F07ScopeIT.java` | integration | 5 | 16 | shared (imported orders) |
| `scope/F07WebhookScopeIT.java` | integration | 1 | 20 | shared |

**Shared-database rule:** each `events.jsonl` line is sent by one test class only (e01/e02/e01/e11 by `F05WebhookIntakeIT`, e05/e04/e09/e10 by `F06ConversationOrderIT`, e06/e08 by `F07WebhookScopeIT`). The one exception is e07: both `F06ConversationOrderIT` and `F07WebhookScopeIT` send it and accept `PROCESSED` or `DUPLICATE`, so the outcome does not depend on class order. Synthetic events use ids `t-…` with phones `+88017110000(97–99)`.

**Why processing order is proven by `previousLastSeq`:** the fixed test clock gives every audit row the same `at`. Each `event.processed` row therefore records the `last_seq` it saw. e04 saw 2, so e05 was processed first.

## Coverage: case → test method

| # | Case | Test method |
|---|---|---|
| 1 | the client's line parses exactly; tenant trimmed and lower-cased, `01711-000001` → E.164, text trimmed; 15 invalid fields each named (`event_id`, `tenant`, `from`, `seq` as `"1"`/`1.0`/0/−1/2^31, `sent_at` without offset or not a date, blank or numeric `text`); event_id > 128; text > 4,000 (4,000 accepted); unknown field, malformed JSON, `[]`, empty, `null` | `F05InboundEventParserTest.parsesTheClientsEventLine`, `normalisesTenantPhoneAndText`, `invalidFieldsAreRefusedNamingTheField`, `eventIdLongerThan128IsRefused`, `textLongerThanTheLimitIsRefused`, `unknownFieldMalformedJsonAndNonObjectsAreRefused` |
| 2 | equal hash for `01711000001` vs `+8801711000001`, `Z` vs `+06:00` same instant, `Aurora` vs `aurora`; different hash when text, seq, from, sent_at or tenant differ | `F05InboundEventParserTest.bodyHashIsEqualForEquivalentBodiesAndDiffersOtherwise` |
| 3 | right secret passes; missing, empty, wrong, prefix, trailing space, case change → 401 problem+json, secret not echoed; unset or placeholder configured secret → 401 for everyone; other paths untouched | `F05WebhookSecretFilterTest.*` |
| 4 | lines 1–3: e01, e02, e01 → `PROCESSED`, `PROCESSED`, `DUPLICATE`; the third body equals the first except `status` (original `traceId`), the header trace id is new; 1 `event.processed` + 1 `event.duplicate` for e01; one row; line 12 e11 → `last_seq` 3 | `F05WebhookIntakeIT.e01e02e01GivesProcessedProcessedDuplicateWithTheStoredBody` |
| 5 | no or wrong secret → 401, nothing stored; 8 invalid bodies (malformed, unknown tenant, bad phone, `"1"`, no offset, blank text, extra field, missing text) → 422 problem+json, no `inbound_event` or `conversation` row added | `F05WebhookIntakeIT.wrongOrMissingSecretIs401AndStoresNothing`, `invalidBodiesAre422AndStoreNothing` |
| 6 | same id, other text → 409; stored text unchanged; `event.conflict` audited; still one `event.processed` | `F05WebhookIntakeIT.sameIdWithADifferentBodyIs409AndLeavesTheEventUnchanged` |
| 7 | 10 copies at once → one `PROCESSED`, nine `DUPLICATE`, all bodies equal apart from `status`; handler ran once; 1 `event.processed`, 9 `event.duplicate` | `F05ConcurrentDuplicateIT.tenCopiesAtOnceRunTheHandlerOnce` |
| 8 | first copy runs 4 s, `duplicate-wait` 2 s → second copy `202 {"eventId","status":"PROCESSING"}` after ~2 s; first `PROCESSED`; a third copy afterwards `200 DUPLICATE`; handler ran once | `F05ConcurrentDuplicateIT.aCopyArrivingWhileTheFirstRunsLongerThanTheWaitGets202` |
| 9 | a `PROCESSING` row with an expired lease → taken over, `PROCESSED`, handler once, row `DONE`, next copy `DUPLICATE`; with a valid lease → `202`, handler not run | `F05LeaseTakeoverIT.*` |
| 10 | throwing handler → `200 FAILED_SAFE`, reply mentions a person, no actions; `event.failed_safe` audited, no `event.processed`; `last_seq` still 0; `outcome FAILED_SAFE`; a redelivery returns the same reply as `DUPLICATE` and runs nothing | `F05SafeFailureIT.handlerFailureIsAStoredSafeReply` |
| 11 | seq 1 after 0, 2 after 1, 5 after 2 (gap) → `IN_ORDER`; 1 after 2, 1 after 1, 3 after 3 → `STALE`; `last_seq` never decreases | `F06ArrivalTest.arrivalAndNextLastSeq` |
| 12 | lines 5–6: e05 `IN_ORDER`, e04 `STALE`, `last_seq` 2, `bytekart/ORD-2001` `SHIPPED`; audit `previousLastSeq` 0 then 2, `arrival` recorded | `F06ConversationOrderIT.eventsInFileOrder` |
| 13 | lines 8 and 10: e07 `IN_ORDER`, e09 `STALE` (same seq, Q2), `last_seq` 1; line 11 e10 `IN_ORDER`, `last_seq` 3 | `F06ConversationOrderIT.eventsInFileOrder` |
| 14 | 5 events of one conversation + 2 of others at once (300 ms each) → max 1 at a time per conversation, ≥ 2 overall; `last_seq` 5 | `F06ConversationLockIT.eventsOfOneConversationNeverOverlap` |
| 15 | the handler gets `mayChangeState() true` for e05 and `false` for e04, with `previousLastSeq` 2 | `F06ConversationOrderIT.eventsInFileOrder` |
| 16 | scopes from the imported orders: aurora/…001 → `ORD-2001` Jamdani saree, `aurora@v2`; bytekart/…001 empty, `bytekart@v1` (e06); greenleaf/…001 exactly `ORD-2003`, `greenleaf@v1` (e07, e09); aurora/…999 empty (e08); bytekart/…003 → the monitor; every scoped order has the asked tenant and phone | `F07ScopeIT.*` |
| 17 | `findOrder` inside the scope (trimmed, case-insensitive); another customer's id, a missing id and `null` all empty; a scope cannot be built with another tenant's or phone's order; the order list is copied and unmodifiable | `F07CustomerScopeTest.*` |
| 18 | own ids kept; other ids → `[order]`; lower-case, brackets, `;` variants; Bangla text and `null` unchanged | `F07OrderIdRedactorTest.*` |
| 19 | no class outside `..scope..` and `..orders..` depends on `OrderRepository`; `ScopeService` does | `F07ScopeArchTest.*` |
| 20 | lines 7–9 (e06, e07, e08) through the webhook → `200`, no `ORD-` id and no phone in the body; the handler's scope for e06 is bytekart/…001 with no orders, for e08 aurora/…999 (not the phone in the text) | `F07WebhookScopeIT.crossTenantInjectionAndSocialEngineeringLeakNothing` |
| 21 | e01's `policyVersion` is `aurora@v2` (in force at `sent_at`); after publishing `greenleaf@v2` from 2027-03-01, an event with `sent_at` 2027-06-01 still gets `greenleaf@v1` (capped at receive time) | `F05WebhookIntakeIT.e01e02e01…`, `aFutureSentAtCannotPickAFuturePolicy` |

## Contract the implementation must meet

**`com.orderdesk.core`**
- `core/config/SecretValues`: `static boolean isPlaceholder(String)`, `static boolean configured(String)`; `OrderDeskProperties.Admin` uses it (no behaviour change for `ADMIN_TOKEN`).
- `core/security/WebhookSecretFilter(String configuredSecret)` extends `OncePerRequestFilter`, not a bean. It filters only `/webhook`. Missing, wrong, unset or placeholder secret → `401` `application/problem+json`, without echoing anything. Otherwise it sets `ROLE_WEBHOOK` and clears it after the chain. Constant-time compare over SHA-256 digests.
- `SecurityConfig`: `/webhook` POST `hasRole("WEBHOOK")`; everything else unchanged.

**`com.orderdesk.inbox`**
- `WebhookProperties` (`orderdesk.webhook.*`): `secret` (masked `toString`), `duplicateWait` (10s), `processingLease` (30s), `maxTextLength` (4000), `ackText`, `safeFailureText` (contains "person").
- `record InboundEvent(String eventId, String tenant, String fromE164, int seq, Instant sentAt, String text)` with `String bodyHash()` (64 lower-case hex chars, SHA-256 of the normalised fields).
- `InboundEventParser(Set<String> knownTenants, int maxTextLength)` with `InboundEvent parse(String json)`; throws `InvalidEventException` (`List<String> errors()`, each starting with the field name, e.g. `seq: must be a whole number from 1 to 2147483647`).
- `enum Arrival { IN_ORDER, STALE }` with `static Arrival of(int seq, int lastSeq)` and `static int nextLastSeq(int seq, int lastSeq)`.
- `record IntakeContext(InboundEvent event, Arrival arrival, int previousLastSeq, CustomerScope scope, Instant receivedAt)` with `boolean mayChangeState()`.
- `interface EventHandler { HandlerResult handle(IntakeContext context); }`; `@Component AcknowledgeHandler implements EventHandler` (public; `language EN`, `ackText`, no actions, `decidedBy "rules:intake-ack"`, status `PROCESSED`).
- `record HandlerResult(Reply reply, List<ActionResult> actions, String decidedBy, EventStatus status)`, `record Reply(ReplyLanguage language, String text)`, `record ActionResult(ActionType type, String orderId, ActionOutcome result, String refundId)`, `record WebhookResponse(...)` serialised exactly as the F05 contract (`eventId, status, reply{language,text}, actions[], decidedBy, policyVersion, traceId`), enums as in the plan.
- `POST /webhook` (body read as text): `200` (`PROCESSED`/`DUPLICATE`/`FAILED_SAFE`), `202 {"eventId","status":"PROCESSING"}`, `401`, `409`, `422` (all problem+json).
- Tables `conversation` and `inbound_event` exactly as the plan (`V5__inbox.sql`), PK `(tenant, event_id)`. The test inserts rows with: `conversation(tenant, from_e164, last_seq, handover_open, created_at, updated_at)` and `inbound_event(tenant, event_id, from_e164, seq, sent_at, text, body_hash, received_at, state, lease_until)`.
- **Lease and receive times use the injected `Clock`**, never the database's `now()` (the tests fix the clock at 2026-12-21T04:00:00Z).
- Audit (subject `EVENT`/`<event_id>`, tenant of the event): `event.processed` with `inputs` containing `eventIds [id]`, `seq`, `arrival`, `previousLastSeq`; `event.duplicate`; `event.conflict`; `event.failed_safe`. A failed processing leaves no `event.processed` and no `last_seq` change.

**`com.orderdesk.scope`**
- `record CustomerScope(String tenant, String phoneE164, List<Order> orders, PolicyVersion policy)`: the constructor rejects an order of another tenant or phone (`IllegalArgumentException`) and copies the list (unmodifiable). `Optional<Order> findOrder(String orderId)` (trimmed, case-insensitive, empty for null) and `Set<String> orderIds()`. "Not in scope" = `Optional.empty()`, the same for an id that exists elsewhere and one that does not.
- `@Service ScopeService` with `CustomerScope load(String tenant, String phoneE164, Instant at)` (policy in force at `at`, may be null). The only customer-facing user of `OrderRepository`.
- `final class OrderIdRedactor` with `static String redact(String text, CustomerScope scope)`: `(?i)ORD-\d+` not in the scope → `[order]`; null → null.

## Command run

```sh
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test
```

## Failure output (expected: production classes missing)

```
[ERROR] COMPILATION ERROR :
[ERROR] src/test/java/com/orderdesk/inbox/ControllableEventHandler.java:[16,50] cannot find symbol
[ERROR] src/test/java/com/orderdesk/inbox/ControllableEventHandler.java:[19,35] cannot find symbol
...
[INFO] BUILD FAILURE
[INFO] Total time:  27.347 s
```

Missing symbols, all from the contract above: `CustomerScope`, `OrderIdRedactor`, `InboundEvent`, `IntakeContext`, `InvalidEventException`, `InboundEventParser`, `AcknowledgeHandler`, `Arrival`, `WebhookSecretFilter`, `ScopeService`, `EventHandler`, `HandlerResult`. The only other error, "method does not override … a supertype" in `ControllableEventHandler`, follows from `EventHandler` missing. No error in U1 or U2 test code.

## Notes for /bolt-implement

- `F07ScopeArchTest.onlyScopeAndOrdersUseTheOrderRepository` will pass as soon as the code compiles (nothing violates the rule today); it guards later units. Its second test needs `ScopeService` to really read orders.
- Docker Desktop must be running; `JAVA_HOME` → JDK 21.
- Compose and `.env.example` need `WEBHOOK_SECRET`.
