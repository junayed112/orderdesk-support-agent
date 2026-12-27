---
unit: U5
name: Customer actions
features: F11, F12, F13, F14
status: done
finished: 2026-12-26
---

# U5 Customer actions: log

## Feature status (final test run, 2026-12-26)

| Feature | Test classes | Tests passing | Runtime verified |
|---|---|---|---|
| F11 Order lookup | `actions/F11LookupActionTest`, `F11LookupIT` | 8/8 | yes (e09 Bangla, status + delivery estimate) |
| F12 Cancel | `actions/F12CancelPolicyTest`, `F12CancelIT`, `F12ConcurrentCancelIT`, `F12FallbackNeverCancelsIT` | 18/18 | fallback path only (no keys): handed over, no change; e04 `SUPERSEDED` |
| F13 Address change | `actions/F13AddressChangePolicyTest`, `F13AddressChangeIT` | 14/14 | fallback path only: e05 handed over (`MODEL_DOWN`), order unchanged |
| F14 Handover | `actions/F14ActionGatesTest`, `agent/F14ActionRepliesTest`, `agent/F14AgentHandlerRoutingTest`, `handover/F14HandoverIT`, `F14ConcurrentHandoverIT`, `F14HandoverAdminIT` | 24/24 | yes (one open per conversation, notes, admin list/close/409/404, reopen) |
| F06 rule finished in U5 | `actions/F06SupersededIT` | 3/3 | yes (e04) |
| Code review #1 | `inbox/F05FailSafeKeepsDecisionIT` | 1/1 | covered by test |

- **U5 tests:** 68/68 (plus cases added to U3/U4 classes).
- **Whole suite (U1 to U5):** 454/454 (`./mvnw -B test`, 3:25).
- `scripts/verify-data.sh`: OK (10 files unchanged).

## Unit

- **U5 Customer actions:** F11 Order lookup, F12 Cancel, F13 Address change, F14 Handover.
- **Done when:** lookup, cancel, address change and handover follow each brand's policy.

## Accepted decisions

Answers to the plan's open questions (2026-12-26: "accepting the proposals"):

1. **Reply wording:** every action outcome uses a fixed template (`ReplyKind.templateOnly()`). The model may word `POLICY_ANSWER`, `GENERAL`, and (as in U4) `REQUEST_RECORDED` and `NEEDS_INFO`.
2. **Rules fallback:** a cancel, address change or refund request decided by `fallback:rules` is never carried out; it is handed over with `MODEL_DOWN`.
3. **Handover reasons opened in U5:** `CUSTOMER_ASKED`, `LOW_CONFIDENCE`, `UNDECIDED_ORDER`, `POLICY_NOT_COVERED`, `LATE_MESSAGE`, `MODEL_DOWN`. `GUARD_FAILED` comes in U7.
4. **greenleaf prepaid cancel:** handed over (`POLICY_NOT_COVERED`); the policy only speaks about COD.
5. **New address:** used only if it appears in the customer's own message (case and spaces ignored), otherwise `NEEDS_INFO`. **Tightened in code review (#3, #5):** it must also look like a whole address and contain no phone, link, e-mail or markup.
6. **Closing a handover:** `POST /admin/handovers/{id}/close` (admin token, audited `HUMAN`). **Changed in code review (#4):** `?tenant=` is required.
7. **`conversation.handover_open`:** dropped by V8; the `handover` table is the only source of truth.
8. **Superseded:** any state-changing action on the same order, whatever its result, in a later decision of the same conversation, read from `inbound_event.decision`.

Other decisions:
- **Precedence (changed in code review #6, user agreed):** injection → another person → order not in scope → explicit handover → several orders without an id (`NEEDS_INFO`) → no orders (`NO_ORDERS_ON_NUMBER`) → stale and state-changing (`SUPERSEDED` or `LATE_MESSAGE`) → route by intent.
- **Gates for state-changing intents, in order:** handover open (note, no action) → model down (`fallback:*`) → low confidence. A lookup has no gates.
- **Order writes:** conditional updates on `(tenant, order_id, status)`. When 0 rows change, the row is read again once (through `ScopeService.reloadOrder`, tenant + phone) and decided again; a second loss is handed over.
- **One transaction:** the order change, the handover, the action audits and the stored decision commit together, in the conversation turn.
- **Fail-safe (code review #1):** a failure after the decision committed replies from the stored decision, never "nothing happened".

## Domain words to keep

- **Tables:** `handover` (`id`, `tenant`, `from_e164`, `reason`, `notes` jsonb, `status`, `opened_event_id`, `created_at`, `closed_at`, `closed_by`; partial unique index `handover_one_open` on `(tenant, from_e164) where status = 'OPEN'`). `conversation.handover_open` is gone. `audit_entry.subject_type` includes `HANDOVER`.
- **Packages and classes:**
  - `actions`: `CustomerActions`, `ActionService`, `ActionDecision`, `ActionVerdict`, `CancelPolicy`, `AddressChangePolicy`, `LookupAction`, `ActionGate`, `ActionGates`, `SupersededCheck`.
  - `handover`: `Handover`, `HandoverNote`, `HandoverOutcome`, `HandoverReason`, `HandoverStatus`, `HandoverRepository`, `HandoverService`, `HandoverAdminController`.
  - `orders.OrderActionRepository`; `scope.ScopeService.reloadOrder`.
- **Enums:**
  - `ActionVerdict`: `ALLOWED`, `ALREADY_DONE`, `REFUSED`, `NOT_COVERED`, `UNDECIDED_ORDER`, `NEEDS_INFO`.
  - `ActionGate`: `HANDOVER_OPEN`, `MODEL_DOWN`, `LOW_CONFIDENCE`.
  - `HandoverReason`: `CUSTOMER_ASKED`, `LOW_CONFIDENCE`, `UNDECIDED_ORDER`, `POLICY_NOT_COVERED`, `LATE_MESSAGE`, `MODEL_DOWN`, `GUARD_FAILED`.
  - `ReplyKind` (new): `ORDER_STATUS`, `ORDER_UNCONFIRMED`, `CANCEL_DONE`, `CANCEL_REFUSED`, `ADDRESS_CHANGED`, `ADDRESS_REFUSED`, `ADDRESS_NEEDED`, `HANDOVER_OPENED`, `HANDOVER_ALREADY_OPEN`.
- **Audit actions:** `action.lookup`, `action.cancel`, `action.address_change`, `action.refund_request` (subject `ORDER`); `order.status_changed`, `order.address_changed`; `handover.opened`, `handover.noted`, `handover.closed` (subject `HANDOVER`, with the policy version); `event.failed_safe` gains `fromDecision`.
- **Endpoints:** `GET /admin/handovers?tenant=&status=&limit=`; `POST /admin/handovers/{id}/close?tenant=` with `{note}`.
- **Config:** `orderdesk.handover.admin-list-limit` (`HANDOVER_ADMIN_LIST_LIMIT`, default 200).
- **Templates:** variants `KIND.<status|reason>` (e.g. `CANCEL_REFUSED.SHIPPED`, `HANDOVER_OPENED.CUSTOMER_ASKED`, `ADDRESS_CHANGED.NO_ADDRESS`); `statuses` gives `{statusText}`.
- **Invariants:** U5-I1 (an order status changes at most once: conditional update), U5-I2 (code decides every action), U5-I3 (gates before any change), U5-I4 (at most one open handover per conversation), U5-I5 (one transaction), U5-I6 (action outcomes are templates).

## Tests

```sh
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F11*,F12*,F13*,F14*,F06SupersededIT,F05FailSafeKeepsDecisionIT'
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test
```

- **New test classes:**
  - unit: `actions/F11LookupActionTest`, `F12CancelPolicyTest`, `F13AddressChangePolicyTest`, `F14ActionGatesTest`; `agent/F14AgentHandlerRoutingTest`, `F14ActionRepliesTest`;
  - integration: `actions/F11LookupIT`, `F12CancelIT`, `F12ConcurrentCancelIT`, `F12FallbackNeverCancelsIT`, `F13AddressChangeIT`, `F06SupersededIT`; `handover/F14HandoverIT`, `F14ConcurrentHandoverIT`, `F14HandoverAdminIT`; `inbox/F05FailSafeKeepsDecisionIT`;
  - support: `support/ActionsIntegrationTest` (own Postgres, model stub, 5 s call timeout), `actions/ActionTestData`.
- **Changed U3/U4 tests:** `F10AgentHandlerTest`, `F10ReplyTemplatesTest`, `F10ReplyComposerIT`, `F10ReplyGuardReviewTest`, `F10WebhookAgentIT`, `F10WebhookFallbackIT`, `F06ConversationOrderIT`, `F05WebhookIntakeIT`, `F05DecisionResumeIT`, `F05LeaseTakeoverIT` (fixtures), `AgentTestData` (public).
- **Concurrency:** `F12ConcurrentCancelIT` (repository and webhook level: exactly one cancel), `F14ConcurrentHandoverIT` (6 racers: one handover, the rest notes).

## Files changed

| File | Change |
|---|---|
| `db/migration/V8__actions.sql` (new) | `handover` table; drop `conversation.handover_open`; `subject_type` gains `HANDOVER` |
| `actions/` (new, 11 classes) | policies, gates, routing, superseded check, action audits |
| `handover/` (new, 8 classes) | handover model, repository, service, admin API |
| `orders/OrderActionRepository` (new) | conditional cancel and address updates |
| `scope/ScopeService` | `reloadOrder` |
| `agent/AgentHandler`, `ReplyKind`, `ReplyComposer`, `ReplyTemplates`, `ReplyGuard` | actions routing, new kinds, `templateOnly()`, `templateReply`, guard on customer text, safe `toInt` |
| `inbox/ConversationService`, `ConversationRepository` | fail-safe from the stored decision; no `handover_open` |
| `audit/SubjectType` | `HANDOVER` |
| `resources/replies/templates.json` | 9 kinds × 3 languages, variants, status words |
| `application.yml` | `orderdesk.handover.admin-list-limit` |

- **Migration added:** `V8__actions.sql` (applied on the dev database: `Migrating schema "public" to version "8 - actions"`).

## Code review (2026-12-26)

`/code-review` found 6 issues (all important; #4 security). The user had all of them fixed, plus a seventh point raised in `build.md`. Each fix has a test that fails with the fix undone. Details: `aidlc/code-review/U5.md` (local, git-ignored).

| # | Finding | What was done |
|---|---|---|
| 1 | A failure after a committed action replied `FAILED_SAFE` with no actions | `failSafe` replies from the stored decision |
| 2 | A huge number crashed `ReplyGuard` | `toInt` returns -1; the check fails, the template is used |
| 3 | A fragment of the message could become the address | `usableAddress` (length, parts, number or marker word) |
| 4 | Handover close by id alone (security) | `?tenant=` required; tenant on every handover query |
| 5 | Customer text in action replies was unchecked | no phone/link/e-mail/markup in an address; guard on template replies with customer text |
| 6 | A late cancel with no orders paged a person | order checks before the late-message rule (plan changed, user agreed) |
| 7 | Handover audit rows had no policy version | recorded on opened, noted and closed rows |

- **Full suite after the fixes:** 454/454.

## Where an AI tool was wrong (for `docs/ai-usage.md` and the README)

From `build.md`:
1. **Order ids repeat across tenants:** a `/bolt-test` test assumed aurora has no `ORD-1051`; the data has it in all three tenants.
2. **Phones repeat across tenants:** a test used a "bytekart phone" that is also an aurora customer, so its isolation check proved nothing.
3. **Lambda name clash** in a test edit (`f` already defined).
4. **Missed fixtures:** dropping `handover_open` without searching the tests broke two U3/U4 fixtures.
5. **Architecture rule:** the first `ActionService` read orders with `OrderRepository`, which F07's rule forbids; fixed in code through `ScopeService`.
6. **Timing-dependent tests:** the 1 s model timeout made an action test fail under memory pressure (a safe `MODEL_DOWN` handover instead of the expected cancel); the action test base uses 5 s.
7. **During the review fixes:** two new ITs used unsuitable customers (a SHIPPED order; a shared customer that made an older test stale); an IT used a phone number that U4's other-person check refuses first; the first mutant for #2 undid only half the fix.
8. **The review itself** found 6 real gaps in Claude-written U5 code (above), including a cross-tenant admin action and an address check a model could satisfy with a fragment.

## Still open

- Refund requests that pass the gates are `REQUEST_RECORDED` with no action: refunds are U6.
- `GUARD_FAILED` handovers and the F19 fault design: U7.
- A real cancel and address change were verified only through WireMock; at runtime, without model keys, every state-changing request is handed over (Q2). The real-model run needs the user's `ANTHROPIC_API_KEY`.
- The handover admin API has one admin token for all tenants; per-tenant operators are not modelled.
- Carried forward from U4: no delivery date in the export; a DB role for the append-only tables (U8); app image build time (U8).
