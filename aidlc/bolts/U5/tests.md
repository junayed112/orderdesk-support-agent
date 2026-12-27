---
unit: U5
features: F11, F12, F13, F14
status: done
---

# U5 Customer actions: tests

## Test paths

**New unit tests (41):**
- `src/test/java/com/orderdesk/actions/F11LookupActionTest.java` (5)
- `src/test/java/com/orderdesk/actions/F12CancelPolicyTest.java` (8)
- `src/test/java/com/orderdesk/actions/F13AddressChangePolicyTest.java` (8)
- `src/test/java/com/orderdesk/actions/F14ActionGatesTest.java` (4)
- `src/test/java/com/orderdesk/agent/F14AgentHandlerRoutingTest.java` (7)
- `src/test/java/com/orderdesk/agent/F14ActionRepliesTest.java` (9)

**New integration tests (22):**
- `src/test/java/com/orderdesk/actions/F11LookupIT.java` (3)
- `src/test/java/com/orderdesk/actions/F12CancelIT.java` (7)
- `src/test/java/com/orderdesk/actions/F12ConcurrentCancelIT.java` (2)
- `src/test/java/com/orderdesk/actions/F12FallbackNeverCancelsIT.java` (1)
- `src/test/java/com/orderdesk/actions/F13AddressChangeIT.java` (3)
- `src/test/java/com/orderdesk/actions/F06SupersededIT.java` (2)
- `src/test/java/com/orderdesk/handover/F14HandoverIT.java` (1)
- `src/test/java/com/orderdesk/handover/F14ConcurrentHandoverIT.java` (1)
- `src/test/java/com/orderdesk/handover/F14HandoverAdminIT.java` (2)

**New support:**
- `support/ActionsIntegrationTest.java`: the U5 integration base. It has its own PostgreSQL, because the actions change orders and the shared database of U1–U4 must stay untouched. The client's orders are imported at start, with a fixed clock and the primary model stubbed by WireMock.
- `actions/ActionTestData.java`: orders, scopes and understandings for the unit tests.

**Changed tests**, which now assert U5's contract (these assertions fail until U5 is built):

| Test | Change | Why |
|---|---|---|
| `agent/F10ReplyComposerIT` | + `anActionReplyIsATemplateWithNoModelCall` | Q1 |
| `agent/F10ReplyTemplatesTest` | the every-kind loop renders the new kinds with their facts; a template-only kind may make an `ACTION_CLAIM` ("cancelled"), every other check still applies | Q1: templates tell what code did |
| `agent/F10AgentHandlerTest` | `new AgentHandler(context -> Optional.empty())` | the handler now takes `CustomerActions`; with no action the U4 kinds are unchanged |
| `agent/F10WebhookAgentIT` | per-event `actions`; e04 `SUPERSEDED`; ORD-2001 stays `SHIPPED` with no address; one handover (aurora …001 `CUSTOMER_ASKED`) | the 12 lines on the model path (plan: "all 12 lines through the webhook") |
| `agent/F10WebhookFallbackIT` | per-event `actions`; e04 `SUPERSEDED`; two `MODEL_DOWN` handovers (aurora with 3 notes, bytekart with 1) | the 12 lines on the fallback path (Q2) |
| `inbox/F06ConversationOrderIT` | e04 is `SUPERSEDED` with no actions | U3 Q3 said this assertion arrives in U5 |
| `inbox/F05WebhookIntakeIT` | e01 (rules) reports `REFUND_REQUEST` `HANDED_OVER` | Q2: a fallback guess never acts |
| `agent/AgentTestData` | made `public` | reused by the `actions` tests |

**Customers per integration class** (they share one database, so no two classes change the same order):
- `F11LookupIT`: greenleaf `…001` (e07, e09), bytekart `…001` (e06), the first UNDECIDED order in the import.
- `F12CancelIT`: bytekart ORD-1005, ORD-1033, ORD-1051; aurora ORD-1001; greenleaf ORD-1003, ORD-1005, ORD-1000.
- `F12ConcurrentCancelIT`: bytekart ORD-1007, ORD-1057.
- `F12FallbackNeverCancelsIT`: bytekart ORD-1016.
- `F13AddressChangeIT`: bytekart `…003` (e05), ORD-1002, ORD-1029.
- `F06SupersededIT`: bytekart ORD-1011, greenleaf ORD-1006.
- `F14HandoverIT`: aurora `+8801716480894`.
- `F14ConcurrentHandoverIT`: aurora `+8801717784483`.
- `F14HandoverAdminIT`: bytekart ORD-1041 (`+8801717784483`), aurora `+8801715032582`.

Every test that acts on an order first checks the order's imported status (`assumeStatus`), so a data surprise fails clearly instead of passing for the wrong reason.

## Coverage

| Case (plan §4) | Test method |
|---|---|
| e09: PLACED, 2–3 days, Bangla, answered although stale | `F11LookupIT.e09IsAnsweredInBanglaWithStatusAndDeliveryEvenThoughItIsStale` |
| e06: outside the scope = the same words as a missing id | `F11LookupIT.e06AnOrderOfAnotherCustomerIsNotFoundWithTheSameWordsAsAMissingOne`, `F14AgentHandlerRoutingTest.e06AnOrderOutsideTheScopeIsALookupNotFound` |
| UNDECIDED order: no status, `UNDECIDED_ORDER` handover | `F11LookupActionTest.anUndecidedOrderStatesNoStatusAndIsHandedOver`, `anUnknownPaymentIsNotActionableEither`, `F11LookupIT.anUndecidedOrderStatesNoStatusAndIsHandedOver` |
| Delivery fact only for undelivered orders of a brand with an estimate | `F11LookupActionTest.e09APlacedGreenleafOrder…`, `aDeliveredOrderGetsNoDeliveryEstimate`, `aBrandWithoutADeliveryEstimateGetsTheStatusOnly` |
| bytekart SHIPPED cancel → REFUSED with policy wording | `F12CancelPolicyTest.bytekartShippedIsRefused`, `F12CancelIT.aShippedBytekartOrderIsRefusedWithThePolicyWording`, `F14ActionRepliesTest.aCancelRefusalUsesThePolicyWording` |
| aurora (no rule) → `POLICY_NOT_COVERED` | `F12CancelPolicyTest.auroraHasNoCancelRuleSoItIsNotCovered`, `F12CancelIT.auroraHasNoCancelRuleSoAPersonDecides` |
| greenleaf: prepaid → handover (Q4); COD before delivery → DONE | `F12CancelPolicyTest.greenleaf*`, `F12CancelIT.greenleafCancelsACodOrderBeforeDelivery`, `greenleafHandsAPrepaidCancelOver` |
| CANCELLED again → DONE, no write | `F12CancelPolicyTest.anAlreadyCancelledOrderIsDoneWithNoSecondChange`, `F12CancelIT.anAllowedCancelIsStoredAndAuditedAndASecondOneChangesNothing` |
| Cancel stored and audited with old/new status and policy version | `F12CancelIT.anAllowedCancelIsStoredAndAudited…` |
| Concurrent cancels → one status change | `F12ConcurrentCancelIT.eightWritersCancelOneOrderAndExactlyOneSucceeds`, `twoCancelMessagesAtOnceChangeTheOrderOnce` |
| The conditional update with an unexpected status changes nothing; tenant is part of the identity | `F12CancelIT.theConditionalUpdateChangesNothingWhenTheStatusIsNotTheExpectedOne` |
| Fallback "don't cancel my order" → no cancel, `MODEL_DOWN` | `F14ActionGatesTest.aFallbackGuessNeverChangesState`, `F12FallbackNeverCancelsIT`, `F10WebhookFallbackIT` |
| Low confidence → `LOW_CONFIDENCE` handover, no change | `F14ActionGatesTest.lowConfidenceIsHandedOver`, `F12CancelIT.aLowConfidenceCancelIsHandedOver…` |
| Undecided order is never cancelled or changed | `F12CancelPolicyTest.anUndecidedOrderIsNeverCancelled`, `F13AddressChangePolicyTest.anUndecidedOrderIsNeverChanged` |
| e05: ADDRESS_CHANGE REFUSED, address unchanged, audit row | `F13AddressChangePolicyTest.e05ShippedBytekartOrderIsRefused`, `F13AddressChangeIT.e05AShippedOrderIsRefusedOnlyBeforeShippingAndTheAddressStays` |
| PACKED change → stored, old value audited | `F13AddressChangeIT.aPackedOrderGetsTheNewAddressAndTheOldOneIsAudited` |
| Missing address → NEEDS_INFO; the status is checked first | `F13AddressChangePolicyTest.aMissingAddressNeedsInfo`, `theStatusIsCheckedBeforeTheAddress` |
| An address not in the message → NEEDS_INFO (Q5) | `F13AddressChangePolicyTest.anAddressThatIsNotInTheMessageNeedsInfo`, `F13AddressChangeIT.anAddressTheModelInventedIsNeverStored` |
| Brand without an address rule → `POLICY_NOT_COVERED` | `F13AddressChangePolicyTest.aBrandWithoutAnAddressRuleIsNotCovered` |
| e04 after e05 → SUPERSEDED, no CANCEL, not cancelled | `F10WebhookAgentIT`, `F10WebhookFallbackIT`, `F06ConversationOrderIT`, `F06SupersededIT.aLateCancelAfterAnAddressChangeOnTheSameOrderIsSuperseded` |
| A stale cancel with nothing newer on the order → `LATE_MESSAGE` | `F06SupersededIT.aLateCancelWithNothingNewerOnTheOrderIsHandedOver` |
| e11: one handover, apology; resend DUPLICATE; a new ask adds a note | `F14HandoverIT.e11OneHandoverAnApologyNoDuplicateOnResendAndARepeatAddsANote`, `F14ActionRepliesTest.e11ACustomerWhoAskedGetsAnApologyAndTheReplyTime` |
| Racing handover requests → one OPEN row | `F14ConcurrentHandoverIT.sixRacingRequestsOpenOneHandoverAndTheRestBecomeNotes` |
| Cancel while a handover is open → no change, note; lookup answered | `F14ActionGatesTest.anOpenHandoverBlocksFirst`, `F14HandoverAdminIT.whileAHandoverIsOpenNothingChanges…` |
| `GET /admin/handovers`: own tenant only, status filter, 400, 401 | `F14HandoverAdminIT.theListShowsOnlyTheRequestedTenantAndNeedsTheAdminToken` |
| Close → 200, again → 409, unknown → 404; `handover.closed` HUMAN; the bot acts again | `F14HandoverAdminIT.*` |
| Every new kind renders in EN/BANGLISH/BN | `F14ActionRepliesTest.everyActionKindRendersInEveryLanguage`, `F10ReplyTemplatesTest` |
| Action kinds are template-only and never sent to the model (Q1) | `F14ActionRepliesTest.everyActionKindIsTemplateOnly…`, `F10ReplyComposerIT.anActionReplyIsATemplateWithNoModelCall`, `F11LookupIT` (no `REPLY` `llm.call`) |
| Refusals never reach an action | `F14AgentHandlerRoutingTest.anInjectionNeverReachesAnAction`, `anotherPersonNeverReachesAnAction` |
| All 12 lines: statuses, actions and DB state | `F10WebhookAgentIT` (model path), `F10WebhookFallbackIT` (rules path) |

**Changes from the plan's test table:**
- The plan's `F05WebhookActionsIT` is folded into the two existing all-events tests (`F10WebhookAgentIT`, `F10WebhookFallbackIT`). They already run the 12 lines on their own databases, so a third copy would only add a container.
- There is no ArchUnit tenant-filter test. Tenant isolation is proven by behaviour instead: the admin list shows only the requested tenant, and `cancelIfStatus("aurora", "ORD-1051", …)` does not touch `bytekart/ORD-1051`. The code review must check that every new query has a tenant filter.
- The "status changed between read and update, so decide again" path is proven at the repository level (0 rows on an unexpected status) and by the concurrent tests. Building a race through the webhook would need a test hook inside the transaction.

## Contract the implementation must meet

**`com.orderdesk.actions`:**

```java
public interface CustomerActions {                          // AgentHandler depends on this
  Optional<ActionDecision> act(IntakeContext context);      // empty: no action applies, the U4 kind stays
}
@Service class ActionService implements CustomerActions     // routing, gates, superseded check, actions, audit

public record ActionDecision(ActionResult action,           // null for SUPERSEDED
                             ReplyKind kind, List<Fact> facts,
                             HandoverReason handover,       // null when no handover
                             EventStatus status) {}         // PROCESSED or SUPERSEDED

public enum ActionVerdict { ALLOWED, ALREADY_DONE, REFUSED, NOT_COVERED, UNDECIDED_ORDER, NEEDS_INFO }
public final class CancelPolicy {
  public static ActionVerdict decide(Order order, PolicyRules rules);       // rules may be null → NOT_COVERED
}
public final class AddressChangePolicy {
  public static ActionVerdict decide(Order order, PolicyRules rules, String newAddress, String messageText);
}
public final class LookupAction {
  public static ActionDecision decide(Order order, CustomerScope scope);
}
public enum ActionGate {
  HANDOVER_OPEN, MODEL_DOWN, LOW_CONFIDENCE;
  public HandoverReason reason();                           // null, MODEL_DOWN, LOW_CONFIDENCE
}
public final class ActionGates {
  public static Optional<ActionGate> check(Understanding understanding, boolean handoverOpen);
}
```

- **Verdict order, cancel:** UNDECIDED_ORDER → ALREADY_DONE → NOT_COVERED (no rule or no policy) → REFUSED (status) → NOT_COVERED (COD required, not COD) → ALLOWED.
- **Verdict order, address:** UNDECIDED_ORDER → NOT_COVERED → REFUSED → NEEDS_INFO (missing, or not in the message after normalising case and whitespace) → ALLOWED.
- **Gate order:** HANDOVER_OPEN, then MODEL_DOWN (`decidedBy` starts with `fallback:`), then LOW_CONFIDENCE.

**`com.orderdesk.orders`:**

```java
@Repository public class OrderActionRepository {
  public int cancelIfStatus(String tenant, String orderId, OrderStatus expected, Instant now);
  public int changeAddressIfStatus(String tenant, String orderId, OrderStatus expected, String address, Instant now);
}
```

**`com.orderdesk.handover`:**

```java
public enum HandoverStatus { OPEN, CLOSED }
public enum HandoverReason { CUSTOMER_ASKED, LOW_CONFIDENCE, UNDECIDED_ORDER, POLICY_NOT_COVERED, LATE_MESSAGE,
                             MODEL_DOWN, GUARD_FAILED }
public record HandoverNote(Instant at, String eventId, HandoverReason reason, String text) {}
public record Handover(UUID id, String tenant, String fromE164, HandoverReason reason, List<HandoverNote> notes,
                       HandoverStatus status, String openedEventId, Instant createdAt, Instant closedAt,
                       String closedBy) {}
public record HandoverOutcome(Handover handover, boolean opened) {}
@Service public class HandoverService {
  // requires a transaction; the opening event is the first note; a lost insert race becomes a note
  public HandoverOutcome openOrNote(String tenant, String fromE164, HandoverReason reason, String eventId,
                                    String text, Instant now, String policyVersion);
  // code review, 2026-12-26: policyVersion added (invariant 6); close(tenant, id, closedBy, note)
}
```

**`com.orderdesk.agent`:**
- `AgentHandler(CustomerActions actions)`.
- `ReplyKind` gains `ORDER_STATUS`, `ORDER_UNCONFIRMED`, `CANCEL_DONE`, `CANCEL_REFUSED`, `ADDRESS_CHANGED`, `ADDRESS_REFUSED`, `ADDRESS_NEEDED`, `HANDOVER_OPENED` and `HANDOVER_ALREADY_OPEN`.
- `templateOnly()` replaces `refusal()`. It is true for those kinds, the four refusals and `SUPERSEDED_NOTED`; false for `POLICY_ANSWER`, `GENERAL`, `REQUEST_RECORDED` and `NEEDS_INFO`.

**Facts** (keys and params the templates read):

| Kind | Facts |
|---|---|
| `ORDER_STATUS` | `orderStatus` {`item`, `status`}, plus `delivery` (U4's `PolicyFacts`) when the order is undelivered and the policy has an estimate |
| `CANCEL_REFUSED` | `cancelRefused` {`status`}: SHIPPED → "refuse the delivery or request a return"; DELIVERED → "request a return" |
| `ADDRESS_CHANGED` | `addressChanged` {`address`} |
| `ADDRESS_REFUSED` | `addressRefused` {`status`}: "only before shipping" |
| `HANDOVER_OPENED`, `HANDOVER_ALREADY_OPEN` | `handover` {`reason`}: both apologise for `CUSTOMER_ASKED` and say "within N working hours"; `HANDOVER_ALREADY_OPEN` says "already" |

**Webhook `actions`** (U3's `ActionResult` shape, `refundId` null):
- `LOOKUP` / `CANCEL` / `ADDRESS_CHANGE` carry the order id and `DONE`, `REFUSED`, `NEEDS_INFO`, `HANDED_OVER` or `NOT_FOUND`. `NOT_FOUND` has `orderId: null`.
- A gate or a policy gap reports the intent's type with `HANDED_OVER`, e.g. `REFUND_REQUEST` `HANDED_OVER` from the rules.
- An explicit handover request or a `LATE_MESSAGE` handover reports `HANDOVER` `HANDED_OVER` with `orderId: null`.
- A `SUPERSEDED` event has `actions: []`.

**Audit rows** (in the phase-2 transaction):

| Action | Subject | Actor | Contents |
|---|---|---|---|
| `action.lookup`, `action.cancel`, `action.address_change` | `ORDER` / order id | `RULE` | `policy_version`; `output.result` = the outcome name; the output also names the status before |
| `order.status_changed` | `ORDER` | `RULE` | `output` `{"from": "PLACED", "to": "CANCELLED"}` |
| `order.address_changed` | `ORDER` | `RULE` | `output` `{"from": <old or null>, "to": <new>}`, with `policy_version` |
| `handover.opened`, `handover.noted` | `HANDOVER` / handover id | | `output` includes the reason |
| `handover.closed` | `HANDOVER` | `HUMAN` | |

**Admin endpoints** (behind `ADMIN_TOKEN`):
- `GET /admin/handovers?tenant=&status=` → `200` with a JSON array of `{id, tenant, fromE164, reason, notes[], status, createdAt, closedAt, closedBy}`.
  - An unknown tenant gets `400`; no token gets `401`.
- `POST /admin/handovers/{id}/close?tenant=` with `{note}` → `200` with the handover (`status: CLOSED`).
  - Already closed → `409`; unknown id, or another tenant's → `404`; missing or unknown tenant → `400` (code review, 2026-12-26).

**`V8__actions.sql`:**
- adds the `handover` table and its partial unique index `(tenant, from_e164) WHERE status = 'OPEN'`;
- drops `conversation.handover_open`;
- adds `HANDOVER` to `audit_entry.subject_type`.

## Command and output

```sh
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F11*,F12*,F13*,F14*,F06SupersededIT'
```

```
[ERROR] COMPILATION ERROR :
[ERROR] com/orderdesk/actions/F11LookupActionTest.java:[12,30] cannot find symbol
[ERROR] com/orderdesk/actions/F12CancelIT.java:[6,28] cannot find symbol
[ERROR] com/orderdesk/actions/F12ConcurrentCancelIT.java:[6,28] cannot find symbol
[ERROR] com/orderdesk/actions/F14ActionGatesTest.java:[7,30] cannot find symbol
[ERROR] com/orderdesk/agent/F14AgentHandlerRoutingTest.java:[6,29] cannot find symbol
...
[INFO] 100 errors
[INFO] BUILD FAILURE
```

Missing symbols, counted over the first 100 errors (javac stops at 100):

| Count | Symbol |
|---|---|
| 46 | `ActionVerdict` |
| 26 | `CancelPolicy` |
| 20 | `AddressChangePolicy` |
| 12 | `ActionDecision` |
| 10 | `LookupAction` |
| 10 | `ReplyKind.ORDER_STATUS` |
| 8 | `HandoverReason` (variable) |
| 8 | `ActionGates` |
| 8 | `OrderActionRepository` |
| 6 | `ActionGate` |
| 6 | `HandoverReason` (class) |
| 4 each | `ORDER_UNCONFIRMED`, `CANCEL_REFUSED`, `ADDRESS_REFUSED`, `ADDRESS_CHANGED` |
| 2 each | `HANDOVER_OPENED`, `HANDOVER_ALREADY_OPEN`, `CANCEL_DONE`, `ADDRESS_NEEDED`, `ReplyKind.templateOnly()`, `HandoverService`, `CustomerActions` |

The tests fail because U5 is not implemented: the classes they need do not exist yet.
