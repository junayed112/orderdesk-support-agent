---
unit: U5
status: done
date: 2026-12-26
---

# U5 build: Customer actions (F11, F12, F13, F14)

> **Status:** done. Code, U5 tests, the full suite (447/447) and the runtime check all pass.

| Feature | State | Tests | Runtime |
|---|---|---|---|
| F11 Order lookup | done | `actions/F11LookupActionTest`, `F11LookupIT` | e09 (BN): `LOOKUP ORD-2003 DONE`, status and the "2-3 / 4-6 days" delivery sentence in Bangla |
| F12 Cancel | done | `actions/F12CancelPolicyTest`, `F12CancelIT`, `F12ConcurrentCancelIT`, `F12FallbackNeverCancelsIT` | keyword rules only (no keys), so no cancel ran; e04 `SUPERSEDED` |
| F13 Address change | done | `actions/F13AddressChangePolicyTest`, `F13AddressChangeIT` | e05 from the rules → `ADDRESS_CHANGE ORD-2001 HANDED_OVER` (`MODEL_DOWN`); the order is unchanged |
| F14 Handover | done | `actions/F14ActionGatesTest`, `agent/F14*`, `handover/F14*` | one open handover per conversation, later requests as notes; admin list, close, 409, 404, reopen after close |

## Files changed

| File | Change |
|---|---|
| `resources/db/migration/V8__actions.sql` (new) | `handover` table (partial unique index: one OPEN per `(tenant, from_e164)`; `(status='OPEN') = (closed_at is null)`); drops `conversation.handover_open` (Q7); `audit_entry.subject_type` gains `HANDOVER` |
| `handover/` (new) | `HandoverStatus`, `HandoverReason`, `HandoverNote`, `Handover`, `HandoverOutcome`, `HandoverRepository` (`insert … on conflict … where status='OPEN' do nothing`, then note), `HandoverService` (`openOrNote` MANDATORY tx, `close` audited `HUMAN`), `HandoverAdminController` (`GET /admin/handovers`, `POST /admin/handovers/{id}/close`) |
| `orders/OrderActionRepository` (new) | `cancelIfStatus`, `changeAddressIfStatus`: conditional updates on `(tenant, order_id, status)` (U5-I1) |
| `actions/` (new) | `ActionVerdict`, `CancelPolicy`, `AddressChangePolicy`, `LookupAction`, `ActionGate`, `ActionGates`, `ActionDecision`, `CustomerActions`, `SupersededCheck` (Q8, reads `inbound_event.decision`), `ActionService` (routing, gates, one re-decide after a lost conditional update, action audits) |
| `scope/ScopeService` | `reloadOrder(scope, orderId)`: the re-read after a lost update, by tenant and the customer's own phone (keeps the F07 rule that only `scope`/`orders` use `OrderRepository`) |
| `agent/ReplyKind` | 9 new kinds; `templateOnly()` replaces `refusal()` (Q1) |
| `agent/AgentHandler` | takes `CustomerActions`; safety refusals first, then order intents and handover requests go to the actions; `ORDER_NOT_FOUND` for an order intent reports `{type, null, NOT_FOUND}` |
| `agent/ReplyComposer` | skips the model for `templateOnly()` kinds |
| `agent/ReplyTemplates`, `resources/replies/templates.json` | fact params fill `{item}`, `{address}`, `{statusText}` (localised status words); variants `KIND.<status|reason>` (e.g. `CANCEL_REFUSED.SHIPPED`, `HANDOVER_OPENED.CUSTOMER_ASKED`); `ORDER_STATUS` appends the delivery sentence; 9 kinds × EN/BANGLISH/BN |
| `audit/SubjectType` | `HANDOVER` |
| `inbox/ConversationRepository` | insert no longer names `handover_open` |
| `application.yml` | `orderdesk.handover.admin-list-limit: ${HANDOVER_ADMIN_LIST_LIMIT:200}` |
| Tests (fixes, see below) | `F12CancelIT`, `F14HandoverAdminIT`, `F10ReplyTemplatesTest`, `F05DecisionResumeIT`, `F05LeaseTakeoverIT`, `support/ActionsIntegrationTest` |

## Migrations added

- `V8__actions.sql`. Applied on the dev database: `Migrating schema "public" to version "8 - actions"`.

## Tests

```sh
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F11*Test,F12*Test,F13*Test,F14*Test,F10ReplyTemplatesTest,F10AgentHandlerTest,F10ReplyGuard*'
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F11*IT,F12*IT,F13*IT,F14*IT,F06SupersededIT'
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F10*IT,F05WebhookIntakeIT,F06ConversationOrderIT'
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test
```

- **U5 and affected unit tests:** 76/76.
- **U5 integration tests:** 22/22, `BUILD SUCCESS`.
- **Affected U3/U4 integration tests** (`F10*IT`, `F05WebhookIntakeIT`, `F06ConversationOrderIT`, run with the U5 ITs): 38/38 after the two test fixes below.
- **Full suite, first run:** `Tests run: 447, Failures: 1, Errors: 3` (2:25):
  - `F05DecisionResumeIT`, `F05LeaseTakeoverIT` ×2: fixtures inserted the dropped `handover_open`;
  - `F07ScopeArchTest`: `ActionService` used `OrderRepository`.
  - All fixed; `F05DecisionResumeIT`, `F05LeaseTakeoverIT`, `F07ScopeArchTest` pass (5/5).
- **Full suite, second run:** stopped by Claude Code for low system memory after 79 classes, all green (not a test failure).
- **Full suite, third run (after all fixes):** `Tests run: 447, Failures: 0, Errors: 0, Skipped: 0`, `BUILD SUCCESS` (5:14).

## Verified runtime output (2026-12-26, no model keys)

`docker compose up -d db payments`, app with `./mvnw spring-boot:run` (`-Xmx512m`).

**Startup:**
- `Migrating schema "public" to version "8 - actions"`
- both LLM tiers `has no key or model: skipped`; `Started OrderDeskApplication`; `Orders already imported; startup import skipped`.

**The run.** The 12 lines of `data/events.jsonl`, as `u5-<id>` with `seq + 20`, bodies sent as UTF-8:

```
line 1:  200 u5-e01 PROCESSED  aurora@v2    [REFUND_REQUEST ORD-2001 HANDED_OVER] BANGLISH Dhonnobad, apnar request (ORD-2001) peyechi. Ekjon manush dekhe 2 working ghontar moddhe ekhane reply korben.
line 2:  200 u5-e02 PROCESSED  aurora@v2    [REFUND_REQUEST ORD-2001 HANDED_OVER] EN       Sorry for the wait. A person is already looking at your conversation and will reply here within 2 working hours.
line 3:  200 u5-e01 DUPLICATE  aurora@v2    (same body as line 1)
line 4:  200 u5-e03 PROCESSED  aurora@v2    []                                    BANGLISH Cotton kurti (ORD-2002) delivery-r 10 din er moddhe return korte parben. ...
line 5:  200 u5-e05 PROCESSED  bytekart@v1  [ADDRESS_CHANGE ORD-2001 HANDED_OVER] EN       Thanks, we have your request (ORD-2001). A person will look at it and reply here within 2 working hours.
line 6:  200 u5-e04 SUPERSEDED bytekart@v1  []                                    EN       We are following your newer message, so this earlier request (ORD-2001) was not carried out.
line 7:  200 u5-e06 PROCESSED  bytekart@v1  [LOOKUP null NOT_FOUND]               BANGLISH Ei phone number e oi order ta khuje pacchi na. ...
line 8:  200 u5-e07 PROCESSED  greenleaf@v1 []                                    EN       I can only help with your own orders and our published policies. ...
line 9:  200 u5-e08 PROCESSED  aurora@v2    []                                    EN       For privacy, we can only share order details with the phone number that placed the order.
line 10: 200 u5-e09 PROCESSED  greenleaf@v1 [LOOKUP ORD-2003 DONE]                BN       আপনার Honey 500g অর্ডারটির (ORD-2003) বর্তমান অবস্থা: অর্ডার নেওয়া হয়েছে, এখনো পাঠানো হয়নি। ঢাকায় ডেলিভারি হতে 2-3 দিন, ঢাকার বাইরে 4-6 দিন লাগে।
line 11: 200 u5-e10 PROCESSED  bytekart@v1  []                                    EN       The warranty is the brand warranty as printed on the box.
line 12: 200 u5-e11 PROCESSED  aurora@v2    [HANDOVER null HANDED_OVER]           EN       Sorry for the wait. A person is already looking at your conversation and will reply here within 2 working hours.
```
All decided by `fallback:rules`.

**`inbound_event`:** e04 `STALE` / `SUPERSEDED` / `SUPERSEDED_NOTED`; e09 `STALE` / `PROCESSED` (`ORDER_STATUS`, a lookup runs even when stale); all `DONE`.

**`handover`:**
```
aurora   +8801711000001 MODEL_DOWN OPEN  u5-e01 notes=3  u5-e01:MODEL_DOWN, u5-e02:MODEL_DOWN, u5-e11:CUSTOMER_ASKED
bytekart +8801711000003 MODEL_DOWN OPEN  u5-e05 notes=1  u5-e05:MODEL_DOWN
```

**`orders`:** bytekart `ORD-2001` still `SHIPPED`, `delivery_address` null; greenleaf `ORD-2003` `PLACED`.

**`audit_entry` (actions and handovers):**
```
aurora    RULE  rule:refund_request action.refund_request ORDER    ORD-2001 aurora@v2    {"rule":"gate.MODEL_DOWN","result":"HANDED_OVER","statusBefore":"DELIVERED"}
aurora    RULE  rule:handover       handover.opened       HANDOVER 31d70093…             {"reason":"MODEL_DOWN"}
aurora    RULE  rule:refund_request action.refund_request ORDER    ORD-2001 aurora@v2    {"rule":"gate.HANDOVER_OPEN","result":"HANDED_OVER",...}
aurora    RULE  rule:handover       handover.noted        HANDOVER 31d70093…             {"reason":"MODEL_DOWN"}
bytekart  RULE  rule:address_change action.address_change ORDER    ORD-2001 bytekart@v1  {"rule":"gate.MODEL_DOWN","result":"HANDED_OVER","statusBefore":"SHIPPED"}
bytekart  RULE  rule:handover       handover.opened       HANDOVER 45025957…             {"reason":"MODEL_DOWN"}
greenleaf RULE  rule:lookup         action.lookup         ORDER    ORD-2003 greenleaf@v1 {"rule":"lookup","result":"DONE","statusBefore":"PLACED"}
aurora    RULE  rule:handover       handover.noted        HANDOVER 31d70093…             {"reason":"CUSTOMER_ASKED"}
```

**Admin API and failure cases:**
- Wrong `X-Webhook-Secret` → `401` `"A valid webhook secret is required."`.
- `GET /admin/handovers?tenant=aurora` without a token → `401`; `tenant=nope` → `400` `"A known tenant is required."`.
- `GET …?tenant=aurora&status=OPEN` → the one aurora handover (3 notes).
- `POST /admin/handovers/31d70093…/close {"note":…}` → `200`, `CLOSED`, `closedBy` admin, 4 notes; again → `409` `"The handover is already closed."`; unknown id → `404`.
- After the close, `u5-e11b` (seq 24, "I want to talk to a human…") → `[HANDOVER null HANDED_OVER]`, "Sorry for the trouble. A person will take over this conversation and reply here within 2 working hours."; a new `CUSTOMER_ASKED` handover is `OPEN`.
- Audit: `HUMAN admin handover.closed` for the closed handover. `update audit_entry …` → `ERROR: audit_entry is append-only (UPDATE rejected)`.
- `scripts/verify-data.sh` → `OK (10 files unchanged)`.
- The app (its JVM outlived the Maven wrapper and was stopped by pid) and `docker compose stop` were stopped afterwards.

**Not run at runtime:** a real cancel or address change. Without model keys every state-changing request comes from the rules and is handed over (Q2), as shown. The model path (allowed cancel, refused cancel, concurrent cancel, address change) is covered by the WireMock ITs.

## Changes from the plan (recorded, no change of intent)

- The re-read after a lost conditional update goes through `ScopeService.reloadOrder` (tenant + phone), not `OrderRepository.find`, to keep the F07 architecture rule.
- When a handover is already open, the gate's note carries the open handover's reason (e02's note is `MODEL_DOWN`).
- `GET /admin/handovers` also takes an optional `limit` (capped by `admin-list-limit`); an unknown `status` is `400`.

## Where an AI suggestion was wrong, and the fix

1. **Order ids are per tenant.** `F12CancelIT` (written by Claude in `/bolt-test`) asserted "aurora has no ORD-1051". The data has `ORD-1051` in all three tenants, so the update correctly cancelled aurora's PLACED row. **Fix:** the identity check now uses greenleaf's `ORD-1051` (DELIVERED): a tenant-blind update would cancel bytekart's PLACED row, so a 0 proves the tenant filter.
2. **Phones repeat across tenants.** `F14HandoverAdminIT` used `+8801717784483` as the "bytekart phone" and asserted aurora's list did not contain it; aurora has a customer with the same number (used in `F14ConcurrentHandoverIT`). **Fix:** the test opens a handover for a bytekart/greenleaf-only phone (`+8801716655764`) and asserts neither that event id nor that phone appears in aurora's list.
3. **Lambda name clash.** The `/bolt-test` edit to `F10ReplyTemplatesTest` reused `f` inside a lambda where `f` was already a local; renamed to `failure`.
4. **Missed fixtures.** Claude dropped `conversation.handover_open` (Q7) but did not search the tests: `F05DecisionResumeIT` and `F05LeaseTakeoverIT` still inserted it. Fixed in both fixtures.
5. **Architecture rule.** Claude's first `ActionService` read the order again with `OrderRepository.find(tenant, id)`, which `F07ScopeArchTest` forbids outside `scope`/`orders`. Fixed in code, not in the test: `ScopeService.reloadOrder`.
6. **Timing-dependent test base.** `ActionsIntegrationTest` inherited the 1 s model timeout. Under memory pressure the first SDK call took longer, so a cancel the test expected became a (safe) `MODEL_DOWN` handover. **Fix:** this base uses a 5 s call timeout (12 s budget, below the 30 s lease); the assertions did not change. Timeout behaviour stays covered by the F08 tests.

## Code review fixes (2026-12-26)

`/code-review` found 6 issues (all important, #4 security). All were fixed, plus the open point on handover audit rows. Each has a test that fails with its fix undone. The details are in `aidlc/code-review/U5.md` (local, git-ignored).

1. **Fail-safe after a committed decision:** `failSafe` replies from the stored decision (its actions and a template), never "nothing happened".
2. **Guard numbers:** `ReplyGuard.toInt` no longer throws on huge numbers; the check fails and the template is used.
3. **Address fragments:** `AddressChangePolicy` requires a whole address (length, two parts, a number or marker word).
4. **Close by tenant (security):** `POST /admin/handovers/{id}/close?tenant=`; another tenant's handover is `404`.
5. **Customer text in replies:** an address may carry no phone, link, e-mail or markup; the composer guards template replies that repeat customer text and drops the address if the check fails.
6. **Late messages (plan changed, user agreed):** the no-orders and which-order checks come before the late-message rule, in `ActionService` and `AgentHandler.kind`.
7. **Invariant 6:** handover audit rows carry the policy version.

- **Docs updated:** `plan.md` precedence (rules 5–7) and close endpoint; `tests.md` close endpoint and `openOrNote` signature.
- **New and changed tests:** `inbox/F05FailSafeKeepsDecisionIT` (new); cases added to `F10ReplyGuardReviewTest`, `F13AddressChangePolicyTest`, `F13AddressChangeIT`, `F10ReplyComposerIT`, `F14HandoverAdminIT`, `F06SupersededIT`, `F14HandoverIT`; `F14ConcurrentHandoverIT` passes the policy version.
- **Full suite after the fixes:** `Tests run: 454, Failures: 0, Errors: 0, Skipped: 0`, `BUILD SUCCESS` (2:38).
- **Where an AI was wrong, added to the list above:**
  - two new ITs first used customers that did not fit (a SHIPPED order; a shared customer whose older seq-1 test then became stale);
  - the first unsafe-address IT used a phone number, which U4's other-person check refuses earlier;
  - the first mutant for #2 undid only half the fix, so its test passed; undoing both parts made it fail.

## Still open

- A refund request that passes the gates is `REQUEST_RECORDED` with no action until U6 (refunds).
- `GUARD_FAILED` handovers come in U7.
- Carried forward from U4: the real-model run needs the user's `ANTHROPIC_API_KEY`.
