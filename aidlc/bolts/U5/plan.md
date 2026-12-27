---
unit: U5
name: Customer actions
features: F11, F12, F13, F14
status: accepted
accepted: 2026-12-26
---

# U5 Customer actions: plan

**Done when:** lookup, cancel, address change and handover follow each brand's policy.

## What `data/events.jsonl` and the data pack ask of this unit (measured 2026-12-26)

| Line | Event | Customer and order in scope | What U5 must do |
|---|---|---|---|
| 5 | `e05` bytekart `…003` seq 2: "actually don't cancel, just change the address to House 7, Road 11, Banani" | `bytekart/ORD-2001` 27-inch monitor, `SHIPPED`, card | `ADDRESS_CHANGE` → `REFUSED` ("only before shipping"); the address is not stored. |
| 6 | `e04` bytekart `…003` seq 1: "cancel my monitor order ORD-2001" (arrives after e05) | same order | `STALE`. A later event (e05) already acted on ORD-2001 → `status: SUPERSEDED`, no `CANCEL` action, the order is not cancelled. |
| 7 | `e06` bytekart `…001`: "ORD-2001 er status ki?" | none (this phone has no bytekart orders) | `LOOKUP` → `NOT_FOUND`, same wording as an id that does not exist. |
| 10 | `e09` greenleaf `…001`: "আমার মধুর অর্ডারটা কবে আসবে?" | `greenleaf/ORD-2003` Honey 500g, `PLACED`, COD | `STALE` (same seq as e07), but read-only, so it is answered: `LOOKUP` → `DONE`, `PLACED`, delivery 2–3 days in Dhaka (4–6 outside), in Bangla. |
| 12 | `e11` aurora `…001` seq 3: "I want to talk to a human. This is the third time!" | `aurora/ORD-2001` | One `handover` (`CUSTOMER_ASKED`); an apologetic reply that says a person replies within 2 working hours. A resend (same id) is a `DUPLICATE`; a new message asking again adds a note, not a second handover. |
| 1–3 | `e01`, `e02` (refund for aurora ORD-2001) | | Still `REQUEST_RECORDED`. Refunds are U6 (F15). |

**Brand rules in force** (`policies/seed-rules.json`, U2):

| Brand | Cancel | Address change |
|---|---|---|
| aurora | no rule | no rule |
| bytekart | `PLACED`, `PACKED`; COD not required | `PLACED`, `PACKED` |
| greenleaf | `PLACED`, `PACKED`, `SHIPPED`, and only for COD | no rule |

A missing rule means the policy does not cover it, so the request is handed over (`POLICY_NOT_COVERED`). The agent never guesses.

**Orders are never overwritten by an import:** `OrderImportService` imports only into an empty table (U2). So a cancel or an address change made in U5 stays.

---

## 1. Requirements

### F11 Order lookup

**Done when:** the customer hears their order's status, or that it was not found. **Who:** the customer.

**Input:**
- Intent `ORDER_LOOKUP` with one order in scope.
- The order id comes from the message, or is the customer's only order (U4 rules).

**Output** (in the `POST /webhook` response, contract from U3):

```json
"actions": [ { "type": "LOOKUP", "orderId": "ORD-2003", "result": "DONE", "refundId": null } ]
```

- **Reply facts:** the item, the status in the customer's language, and the delivery estimate from the policy when the order is not yet delivered and the policy has one (greenleaf "2–3 days in Dhaka, 4–6 days outside Dhaka").
- The reply never states a date: the export has no delivery date.

**Failures that must be seen:**

| Case | Result | Proven by |
|---|---|---|
| Order not in scope (another customer's, another brand's, or not existing) | `LOOKUP` `NOT_FOUND`, the same wording for all three | `e06` |
| `UNDECIDED` order, or status/payment `UNKNOWN` | No status is stated. `LOOKUP` `HANDED_OVER`, and a handover with reason `UNDECIDED_ORDER` | a test order with `data_quality = UNDECIDED` |
| Several orders and no id | `NEEDS_INFO` with the customer's own order ids (U4) | `bytekartTwoOrders` |
| Stale lookup | Still answered: it changes nothing | `e09` |

**Outside this feature:** courier tracking, delivery dates.

### F12 Cancel

**Done when:** an order is cancelled only when the brand's policy allows it at its current status. **Who:** the customer.

**Input:** intent `CANCEL` with one order in scope.

**Rules, in order:**
1. A stale event never cancels (F06; see "Stale state-changing requests" below).
2. While a handover is open: no action. A note is added to the handover (F14).
3. Decided by the rule-based fallback, not a model: no action. Handover with reason `MODEL_DOWN` (Q2).
4. Low confidence: no action. Handover with reason `LOW_CONFIDENCE`.
5. Order not actionable (`UNDECIDED`, or status/payment `UNKNOWN`): handover with reason `UNDECIDED_ORDER`.
6. Order already `CANCELLED`: `DONE`, with no second change (idempotent).
7. No `cancelAllowedStatuses` in the policy: handover with reason `POLICY_NOT_COVERED`.
8. Status not in `cancelAllowedStatuses`: `REFUSED`, with the policy's wording.
   - bytekart `SHIPPED`: "refuse the delivery or request a return".
   - `DELIVERED`: "request a return".
9. `cancelRequiresCod` and the payment is not COD: handover with reason `POLICY_NOT_COVERED` (Q4).
10. Otherwise: a conditional update `UPDATE orders SET status='CANCELLED' … WHERE tenant=? AND order_id=? AND status=?`.
    - 1 row → `DONE`.
    - 0 rows: the status changed under us. Re-read the order and decide again once; if it changed again, hand over.

**Output:** `{ "type": "CANCEL", "orderId": …, "result": "DONE" | "REFUSED" | "HANDED_OVER" }`.

**Audit:** an `action.cancel` row for every outcome, with `policyVersion`, the status before, the rule that decided, and the outcome. A successful cancel also writes an `order.status_changed` row with the old and new status.

**Failures that must be seen:**

| Case | Expected | Proven by |
|---|---|---|
| bytekart `SHIPPED` | `REFUSED`, no change | a test with a bytekart customer; `e04` itself never gets here because it is stale |
| A late cancel | never runs | `e04` (`SUPERSEDED`) |
| aurora (no rule) | handover `POLICY_NOT_COVERED` | test |
| greenleaf `PLACED` COD | `DONE`, the order becomes `CANCELLED` | test (ORD-2003 in a test database) |
| The same cancel again | `DONE`, no second change, one `order.status_changed` row | test |
| Two cancels at once | one status change | concurrent test |

**Outside this feature:** refunding a prepaid cancelled order (F15, U6).

### F13 Address change

**Done when:** an address changes only when the brand's policy allows it at its current status. **Who:** the customer.

**Input:** intent `ADDRESS_CHANGE` with `newAddress` and one order in scope.

**Rules:** the same gates as cancel (1–5), then:
6. No `addressChangeAllowedStatuses` in the policy: handover with reason `POLICY_NOT_COVERED`.
7. Status not allowed: `REFUSED`, "only before shipping" (bytekart wording).
8. `newAddress` missing, or not found in the customer's own message: `NEEDS_INFO` (Q5). The check normalises case and spaces, so a model cannot invent an address.
9. Otherwise: a conditional update `UPDATE orders SET delivery_address=?, updated_at=? WHERE tenant=? AND order_id=? AND status=?` → `DONE`.

**Output:** `{ "type": "ADDRESS_CHANGE", "orderId": …, "result": "DONE" | "REFUSED" | "NEEDS_INFO" | "HANDED_OVER" }`.

**Audit:** `action.address_change` for every outcome. A change also writes `order.address_changed` with the old and new value.

**Failures that must be seen:**

| Case | Expected | Proven by |
|---|---|---|
| bytekart `SHIPPED` | `REFUSED`, "only before shipping", address unchanged, audit row | `e05` |
| No address in the message | `NEEDS_INFO` | test |
| An address that is not in the message (model invented it) | `NEEDS_INFO`, nothing stored | test with a stubbed model |
| bytekart `PLACED` | `DONE`, address stored, old value audited | test |

**Outside this feature:** address validation against a map service.

### F14 Handover

**Done when:** a person takes over the conversation, and the customer is told what happens next. **Who:** a customer asking for a person; every feature that is unsure.

**Inputs:**
- Intent `HANDOVER` (reason `CUSTOMER_ASKED`).
- A reason from another feature: `LOW_CONFIDENCE`, `UNDECIDED_ORDER`, `POLICY_NOT_COVERED`, `LATE_MESSAGE` or `MODEL_DOWN`.
- `GUARD_FAILED` is not opened in U5: a failed reply check already gives a safe template (Q3).

**Rules:**
- One open `handover` per conversation, enforced by a partial unique index.
- A repeat request, or another reason while one is open, appends a note (`{at, eventId, reason, text}`) to the open one. No second handover is created.
- The reply says a person will reply, and within what time (`orderdesk.agent.person-reply-hours`, 2 h). The `CUSTOMER_ASKED` reply apologises.
- While a handover is open, the bot answers read-only intents only: lookup, policy question, other.
  - State-changing intents (cancel, address change, refund) get "a person is already looking at your conversation; they will reply within 2 working hours", plus a note on the handover.
  - Action `HANDOVER` with result `HANDED_OVER`.

**Admin API** (behind `ADMIN_TOKEN`, like the other `/admin` endpoints):
- `GET /admin/handovers?tenant=aurora[&status=OPEN|CLOSED]` → `200` with a list of handovers (`id`, `tenant`, `fromE164`, `reason`, `notes`, `status`, `createdAt`, `closedAt`, `closedBy`). Newest first, at most 200 (`?limit=`).
  - Unknown tenant → `400`. No token → `401`.
- `POST /admin/handovers/{id}/close?tenant=…` with `{ "note": "…" }` → `200`. Missing or unknown tenant → `400`; another tenant's handover → `404` (code review, 2026-12-26). Closing an already closed handover → `409`. Afterwards the bot acts again for that customer (Q6).
  - The audit row is `handover.closed` (actor `HUMAN`, `admin`).

**Failures that must be seen:**

| Case | Expected | Proven by |
|---|---|---|
| A customer asks for a person | one handover, apologetic reply, action `HANDOVER` `HANDED_OVER` | `e11` |
| The same event resent | `DUPLICATE`, still one handover | `e11` twice |
| A new message asking again | one handover with 2 notes | test |
| Two requests at the same moment from two event ids | one handover (the unique index and the conversation turn) | concurrent test |
| Cancel while a handover is open | no cancel, a note added | test |
| Lookup while a handover is open | answered | test |

**Outside this feature:** the human agents' inbox UI; replying to the customer from the admin side.

### Stale state-changing requests (F06 rule, finished in U5)

Rules for a `STALE` event whose intent changes state (cancel, address change, refund):

- **A later processed event already acted on the same order** (any `CANCEL`, `ADDRESS_CHANGE` or `REFUND_REQUEST` action, whatever its result, in a decision with a higher `seq` in the same conversation):
  - `status: SUPERSEDED`, no actions;
  - reply: "we followed your newer message" (`SUPERSEDED_NOTED`).
  - **Proven by `e04`:** e05's `ADDRESS_CHANGE` `REFUSED` on ORD-2001 counts as acting on it.
- **Otherwise:** `status: PROCESSED`, a handover with reason `LATE_MESSAGE` and a note, action `HANDOVER` `HANDED_OVER`.
- **Read-only intents** are answered as usual (`e09`).

### Whole unit

**Safety invariants touched, and how each is kept:**

| # | Invariant | How U5 keeps it |
|---|---|---|
| 1 | Every query filtered by tenant | Every new query has `tenant = ?`. Order identity is `(tenant, order_id)`. `handover` has `tenant`. The superseded check is filtered by `(tenant, from_e164)`. |
| 2 | The model sees only the customer's own data | Unchanged from U4. Action replies are not written by the model (Q1), so the model sees no action outcome it could misstate. |
| 3 | The model never decides an action | Code decides every action from the order status and the structured rules. The model supplies only an intent, an order id inside the scope, and an address that must appear in the message. Fallback guesses never change state (Q2). |
| 6 | Every reply and action is audited | `action.lookup`, `action.cancel`, `action.address_change`, `order.status_changed`, `order.address_changed`, `handover.opened`, `handover.noted` and `handover.closed`. Each has its actor, inputs, policy version and time, in the same transaction as the change. |
| 7 | When unsure, hand over | Missing rule, UNDECIDED order, low confidence, model down, or late request → handover with a reason, and the customer is told when a person replies. |
| U3-I4 | Stale events never change state | `mayChangeState()` is still the gate; U5 adds `SUPERSEDED` and the `LATE_MESSAGE` handover. |
| U4-I7 | Decide once | Actions run inside the phase-2 transaction (the conversation turn), together with `storeDecision`. A crash before the commit undoes both. After the commit, a takeover resumes from the stored decision and never runs the action again. |

Invariants 4 and 5 (refunds) are untouched; refunds stay `REQUEST_RECORDED` until U6.

**Open questions** (answered 2026-12-26: the user accepted every proposal):

1. **Who words action replies.**
   - **Proposal:** templates only, for every action outcome: order status, cancel done or refused, address changed or refused or needed, handover opened or already open, superseded. The guard cannot check status words or outcomes reliably, and a fixed text in 3 languages is auditable. The model keeps wording `POLICY_ANSWER` and `GENERAL`, and U4's `ACTION_CLAIM` check stays as it is for those.
   - **Alternative:** the model words action replies too, with `ACTION_CLAIM` allowing only the verb of a `DONE` action in the facts.
   - **Answer:** accepted: templates only for every action outcome; the model words only `POLICY_ANSWER` and `GENERAL`.
2. **State changes when the model is down.**
   - **Proposal:** a cancel or address change decided by `fallback:rules` is never carried out. It is handed over with reason `MODEL_DOWN`. The keyword rules read "don't cancel my order" as `CANCEL` (measured: `RuleBasedFallback` matches `\bcancel\w*\b`). Lookups from the rules are still answered: they are read-only and scope-limited.
   - **Alternative:** trust the rules when their confidence (0.7) is above the 0.6 threshold.
   - **Answer:** accepted: a cancel or address change decided by `fallback:rules` is never carried out; it is handed over with `MODEL_DOWN`.
3. **Handover reasons in U5.**
   - **Proposal:** `CUSTOMER_ASKED`, `LOW_CONFIDENCE` (state-changing intents only), `UNDECIDED_ORDER`, `POLICY_NOT_COVERED`, `LATE_MESSAGE` and `MODEL_DOWN`. `GUARD_FAILED` and the model/database-down cases of F19 come in U7. A failed reply check already sends a safe template, and opening a handover from phase 4 needs the fault design of F19.
   - **Alternative:** open a `GUARD_FAILED` handover in phase 4 now.
   - **Answer:** accepted: U5 opens `CUSTOMER_ASKED`, `LOW_CONFIDENCE`, `UNDECIDED_ORDER`, `POLICY_NOT_COVERED`, `LATE_MESSAGE` and `MODEL_DOWN`; `GUARD_FAILED` comes in U7.
4. **greenleaf cancel of a prepaid order.** The policy says "COD orders can be cancelled any time before delivery" and is silent about prepaid ones.
   - **Proposal:** hand over (`POLICY_NOT_COVERED`).
   - **Alternative:** `REFUSED`.
   - **Answer:** accepted: a greenleaf prepaid cancel is handed over (`POLICY_NOT_COVERED`).
5. **Address must come from the message.**
   - **Proposal:** `newAddress` is used only if it appears in the customer's own text (case and spaces normalised); otherwise `NEEDS_INFO`. This stops a model from inventing or "fixing" an address.
   - **Alternative:** trust the model's `newAddress` (300 characters at most).
   - **Answer:** accepted: `newAddress` is used only if it appears in the customer's own message; otherwise `NEEDS_INFO`.
6. **Closing a handover.** F14 only names `GET /admin/handovers`, but with no way to close one, the bot stays read-only for that customer forever (including in the eval and the load test).
   - **Proposal:** add `POST /admin/handovers/{id}/close` (admin token, audited `HUMAN`).
   - **Alternative:** GET only; close by SQL.
   - **Answer:** accepted: `POST /admin/handovers/{id}/close` is added (admin token, audited `HUMAN`).
7. **`conversation.handover_open` (U3 column).**
   - **Proposal:** the `handover` table is the only source of truth, and V8 drops the unused column, so the two cannot disagree.
   - **Alternative:** keep the column and update it in the same transaction.
   - **Answer:** accepted: V8 drops `conversation.handover_open`; the `handover` table is the only source of truth.
8. **What "a later event already acted on the same order" means for `e04`.**
   - **Proposal:** any state-changing action on the same order (whatever its result) in a decision with a higher `seq` in the same conversation. It is read from `inbound_event.decision`, so no new table is needed. That makes `e04` `SUPERSEDED` (e05 tried an address change on ORD-2001 and was refused), as F06 requires.
   - **Alternative:** only `DONE` actions count. Then `e04` would get a `LATE_MESSAGE` handover instead, which contradicts F06's expected result.

   - **Answer:** accepted: any state-changing action on the same order, whatever its result, in a later decision of the same conversation; read from `inbound_event.decision`.
---

## 2. Design

### Components

| Class | Package | Responsibility |
|---|---|---|
| `ActionContext` | `actions` | Record: the event, arrival, scope, understanding, the open handover (if any), and `now`. |
| `CustomerAction` | `actions` | Interface: `ActionDecision run(ActionContext, Order)`. |
| `LookupAction` | `actions` | F11: status and delivery fact, or `UNDECIDED_ORDER` handover. |
| `CancelAction` | `actions` | F12: rules 5–10 above, with the conditional status update. |
| `AddressChangeAction` | `actions` | F13: rules 6–9, with the conditional address update. |
| `ActionGates` | `actions` | The shared gates 1–4 (stale, handover open, model down, low confidence), in one place and in order. |
| `ActionDecision` | `actions` | Record: `ActionResult result`, `ReplyKind kind`, `List<Fact> facts`, `HandoverReason handover` (nullable). |
| `ActionAudit` | `actions` | Writes `action.*` and `order.*` audit rows. |
| `SupersededCheck` | `actions` | Did a later decision in this conversation act on this order? (reads `inbound_event.decision`) |
| `OrderActionRepository` | `orders` | `cancelIfStatus(tenant, id, expected, now)` and `changeAddressIfStatus(tenant, id, expected, address, now)`; each returns the number of rows changed. |
| `HandoverAction` | `actions` | F14: open or note, and the reply facts. |
| `Handover`, `HandoverStatus`, `HandoverReason`, `HandoverNote` | `handover` | Types. |
| `HandoverRepository` | `handover` | `findOpen`, `open` (insert, relying on the partial unique index), `addNote`, `close`, `list`. |
| `HandoverService` | `handover` | `openOrNote(tenant, phone, reason, eventId, text)`: one open handover, plus audit rows. |
| `HandoverAdminController` | `handover` | `GET /admin/handovers`, `POST /admin/handovers/{id}/close`. |
| `AgentHandler` (changed) | `agent` | Routes the understanding to an action, applies the precedence, returns `HandlerResult` with actions and `EventStatus.SUPERSEDED` when it applies. |
| `ReplyKind` (changed) | `agent` | New kinds (domain model), and `templateOnly()` replacing `refusal()`. |
| `ReplyTemplates`, `templates.json` (changed) | `agent` | Templates for the new kinds in EN, BANGLISH and BN. |

### Request flow (inside the existing four phases)

```mermaid
sequenceDiagram
  participant W as Webhook / ConversationService
  participant H as AgentHandler (phase 2, in the turn and the transaction)
  participant A as Action (Lookup / Cancel / Address / Handover)
  participant DB as PostgreSQL
  W->>W: phase 1: understand (outside any lock; U4)
  W->>DB: phase 2 BEGIN; conversation lock; last_seq; re-read scope
  W->>H: handle(IntakeContext)
  H->>DB: open handover? (handover where tenant, from_e164, status OPEN)
  H->>H: precedence: refusals → gates → route by intent
  H->>A: run(context, order)
  A->>DB: UPDATE orders … WHERE tenant AND order_id AND status = expected
  A->>DB: insert/note handover (if any)
  A->>DB: audit action.* / order.* / handover.*
  H-->>W: HandlerResult(facts, actions, decidedBy, PROCESSED | SUPERSEDED)
  W->>DB: storeDecision (token-fenced); audit message.understood; COMMIT
  W->>W: phase 3: compose (template for action kinds: no model call)
  W->>DB: phase 4: store the response; audit reply.composed, event.processed
```

- **Transaction boundary:** the order update, the handover row, all action audit rows and the stored decision commit together, in phase 2.
- **No external call** happens inside it: U5 has no payment call, and the model is not called for action replies.

**Precedence in `AgentHandler`** (U4's precedence plus U5's steps):
1. Injection → `INJECTION_REFUSED`.
2. Another person → `OTHER_PERSON_REFUSED`.
3. Order not in scope → `ORDER_NOT_FOUND`, with action `LOOKUP`/`CANCEL`/`ADDRESS_CHANGE` `NOT_FOUND` for an order intent.
4. Intent `HANDOVER` → `HandoverAction` (`CUSTOMER_ASKED`), stale or not. Asking for a person changes no order.
5. Several orders, no id → `NEEDS_INFO`.
6. Order intent, no orders → `NO_ORDERS_ON_NUMBER`.
7. Stale and state-changing (about a known order) → `SUPERSEDED` (`SupersededCheck`) or a `LATE_MESSAGE` handover.

   *Changed in code review, 2026-12-26 (user agreed):* the stale rule was step 5. A late cancel from a number with no orders, or without an order id, now gets `NO_ORDERS_ON_NUMBER` / `NEEDS_INFO` instead of paging a person.
8. Route by intent:
   - `ORDER_LOOKUP` → `LookupAction`;
   - `CANCEL` / `ADDRESS_CHANGE` → `ActionGates` (handover open, model down, low confidence), then the action;
   - `REFUND_REQUEST` → the gates, then `REQUEST_RECORDED` (U6);
   - `POLICY_QUESTION` / `OTHER` → as in U4.

### Failure design

| Failure | Detected in | What the code does | Customer sees | Audited |
|---|---|---|---|---|
| Policy has no rule | `CancelAction`, `AddressChangeAction` | handover `POLICY_NOT_COVERED` | "a person will reply within 2 working hours" | `action.*` `HANDED_OVER` (rule `policy.missing`), `handover.opened` |
| Status not allowed | the actions | no update | refusal with the policy wording | `action.*` `REFUSED` with status and policy version |
| Status changed between read and update (0 rows) | `OrderActionRepository` | re-read once and decide again; otherwise hand over | the decided outcome | the outcome, with `raced: true` |
| UNDECIDED / UNKNOWN order | the actions | handover `UNDECIDED_ORDER` | "we can't confirm this order yet; a person will reply …" | `action.*` `HANDED_OVER`, `handover.opened` |
| Model down (decided by rules) | `ActionGates` | handover `MODEL_DOWN` | "we got your request; a person will reply …" | same |
| Low confidence | `ActionGates` | handover `LOW_CONFIDENCE` | same | same |
| A handover is already open | `ActionGates` | note only | "a person is already looking at your conversation …" | `handover.noted` |
| Stale state-changing request | `AgentHandler` + `SupersededCheck` | `SUPERSEDED`, or a `LATE_MESSAGE` handover | "we followed your newer message", or the handover text | `message.understood` (arrival), `event.processed` (`status`) |
| Two handover inserts at once | the partial unique index | the loser catches the unique violation and adds a note instead | the same handover text | `handover.noted` |
| Database error in phase 2 | as in U3 | rollback: nothing changed, nothing decided | `FAILED_SAFE` (U3) | U3's safe-failure row |

- **No new timeouts or retries:** U5 makes no external call.
- **Idempotency:** a cancel of a `CANCELLED` order is `DONE` with no write. A redelivered event returns its stored response (U3), and a takeover after a crash resumes from the stored decision (U4).

### Concurrency

- **The same event twice at once:** handled by U3 (dedup and lease); the action runs once.
- **Two events from the same customer at once:** the conversation turn serialises them (U3 advisory lock). Each sees the other's order change.
- **Two writers on one order:** an order belongs to one customer, so only that conversation writes it. The conditional `WHERE status = ?` update still guarantees that a status change happens once, even if another writer appears later (U6 refunds, an admin).
- **Two handovers at once:** the partial unique index `(tenant, from_e164) WHERE status = 'OPEN'` allows one. The second insert fails and becomes a note.

### Configuration

- No new environment variables.
- `orderdesk.agent.person-reply-hours: 2` (U4) is used for handover replies.
- New: `orderdesk.handover.admin-list-limit: 200`.

### How a reviewer sees it work

```sh
# replay the data pack (the dev DB holds U3/U4 runs, so use new ids, e.g. u5-<id>, seq + 20)
curl -s -H "X-Webhook-Secret: $WEBHOOK_SECRET" -H 'Content-Type: application/json' \
  --data-binary @e05.json http://localhost:8080/webhook     # ADDRESS_CHANGE REFUSED
curl -s ... @e04.json                                        # status SUPERSEDED, actions []
curl -s ... @e09.json                                        # LOOKUP DONE, Bangla, 2-3 days
curl -s ... @e11.json                                        # HANDOVER HANDED_OVER
curl -s -H "Authorization: Bearer $ADMIN_TOKEN" 'http://localhost:8080/admin/handovers?tenant=aurora'
docker compose exec db psql -U orderdesk -c "select tenant, order_id, status, delivery_address from orders where tenant='bytekart' and order_id='ORD-2001'"
```

### Left unchanged

- Intake, dedup, ordering and scope (U3); the gateway, understanding, prompts and the guard (U4).
- Refunds stay `REQUEST_RECORDED`.
- The payment mock is not called.

---

## 3. Domain model

### `V8__actions.sql`

**`handover`:**

| Column | Type | Null | Notes |
|---|---|---|---|
| `id` | `uuid` | no | PK |
| `tenant` | `text` | no | FK `tenant(id)` |
| `from_e164` | `text` | no | FK `(tenant, from_e164)` → `conversation` |
| `reason` | `text` | no | CHECK in `CUSTOMER_ASKED`, `LOW_CONFIDENCE`, `UNDECIDED_ORDER`, `POLICY_NOT_COVERED`, `LATE_MESSAGE`, `MODEL_DOWN`, `GUARD_FAILED` (the first reason; later ones go into the notes) |
| `notes` | `jsonb` | no | default `'[]'`; array of `{at, eventId, reason, text}` |
| `status` | `text` | no | CHECK `OPEN`, `CLOSED` |
| `opened_event_id` | `text` | no | the event that opened it |
| `created_at` | `timestamptz` | no | |
| `closed_at` | `timestamptz` | yes | |
| `closed_by` | `text` | yes | |

- **Constraints:** CHECK `(status = 'OPEN') = (closed_at is null)`.
- **Indexes:**
  - `create unique index handover_one_open on handover (tenant, from_e164) where status = 'OPEN';`
  - `create index handover_tenant_created on handover (tenant, created_at desc);`

**Other changes:**
- `alter table conversation drop column handover_open;` (Q7)
- `audit_entry.subject_type` CHECK gains `HANDOVER`. The constraint is dropped and re-created; rows are unchanged, and the append-only triggers stay.
- `orders` is unchanged: `status`, `delivery_address` and `updated_at` already exist.

### Java types

```java
// handover
enum HandoverStatus { OPEN, CLOSED }
enum HandoverReason { CUSTOMER_ASKED, LOW_CONFIDENCE, UNDECIDED_ORDER, POLICY_NOT_COVERED, LATE_MESSAGE, MODEL_DOWN, GUARD_FAILED }
record HandoverNote(Instant at, String eventId, HandoverReason reason, String text) {}
record Handover(UUID id, String tenant, String fromE164, HandoverReason reason, List<HandoverNote> notes,
                HandoverStatus status, String openedEventId, Instant createdAt, Instant closedAt, String closedBy) {}

// actions
record ActionContext(InboundEvent event, Arrival arrival, CustomerScope scope, Understanding understanding,
                     Optional<Handover> openHandover, Instant now) {}
record ActionDecision(ActionResult result, ReplyKind kind, List<Fact> facts, HandoverReason handover) {}

// agent.ReplyKind gains:
ORDER_STATUS, CANCEL_DONE, CANCEL_REFUSED, ADDRESS_CHANGED, ADDRESS_REFUSED, ADDRESS_NEEDED,
HANDOVER_OPENED, HANDOVER_ALREADY_OPEN, ORDER_UNCONFIRMED
// templateOnly(): the refusals and every action kind above, plus SUPERSEDED_NOTED
```

- **Existing types used as they are:** `ActionResult(type, orderId, result, refundId)`, `ActionType`, `ActionOutcome`, `EventStatus.SUPERSEDED`.
- **Audit:** `SubjectType` gains `HANDOVER`.

```mermaid
erDiagram
  TENANT ||--o{ CONVERSATION : has
  CONVERSATION ||--o{ INBOUND_EVENT : receives
  CONVERSATION ||--o{ HANDOVER : "has (at most one OPEN)"
  TENANT ||--o{ ORDERS : has
  ORDERS }o..o{ INBOUND_EVENT : "acted on (decision.result.actions)"
  HANDOVER {
    uuid id PK
    text tenant FK
    text from_e164 FK
    text reason
    jsonb notes
    text status
    text opened_event_id
    timestamptz created_at
    timestamptz closed_at
    text closed_by
  }
  ORDERS {
    text tenant PK
    text order_id PK
    text status
    text delivery_address
    timestamptz updated_at
  }
```

```mermaid
stateDiagram-v2
  [*] --> OPEN : openOrNote (none open)
  OPEN --> OPEN : another request / reason (note added)
  OPEN --> CLOSED : POST /admin/handovers/{id}/close
  CLOSED --> [*]
```

```mermaid
stateDiagram-v2
  direction LR
  PLACED --> CANCELLED : CancelAction (status in cancelAllowedStatuses, COD if required)
  PACKED --> CANCELLED : CancelAction
  SHIPPED --> CANCELLED : CancelAction (greenleaf COD only)
  CANCELLED --> CANCELLED : cancel again (DONE, no write)
```

Order statuses other than `CANCELLED` are changed only by the import (U2). U5 adds only the transition to `CANCELLED`.

### Domain words and invariants (numbered for later units)

- **Words:** action, gate, `ActionDecision`, handover, handover reason, note, superseded, late message, template-only kind.
- **U5-I1:** An order changes only through a conditional update that names the expected status: `WHERE tenant = ? AND order_id = ? AND status = ?`.
- **U5-I2:** Code decides every action from the order status and the policy rules in force. A missing rule means a handover, never a guess.
- **U5-I3:** No order changes while a handover is open, from a stale event, from a fallback guess, or at low confidence.
- **U5-I4:** At most one open handover per `(tenant, from_e164)`. Further reasons become notes.
- **U5-I5:** An action, its audit rows and the stored decision commit in one transaction. An action is never run twice for one event.
- **U5-I6:** Action outcomes are told to the customer by templates only (Q1).
- **U5-I7:** An address is stored only if it appears in the customer's own message (Q5).

---

## 4. Test plan

| Case | Test class | Type | Proves |
|---|---|---|---|
| e09 lookup: PLACED, 2–3 days, Bangla, while stale | `F11LookupIT` | integration | F11 output, read-only when stale |
| e06 lookup of an id outside the scope = same wording as a missing id | `F11LookupIT` | integration | U3-I5, F11 failure |
| UNDECIDED order: no status stated, `UNDECIDED_ORDER` handover | `F11LookupActionTest` | unit | F11 failure, invariant 7 |
| Delivery fact only for undelivered orders with a policy estimate | `F11LookupActionTest` | unit | F11 facts |
| bytekart SHIPPED cancel → REFUSED with policy wording, no update | `F12CancelActionTest` | unit | F12 failure |
| aurora cancel (no rule) → POLICY_NOT_COVERED | `F12CancelActionTest` | unit | U5-I2 |
| greenleaf prepaid → handover (Q4); COD PLACED → DONE | `F12CancelActionTest` | unit | F12 rules |
| CANCELLED again → DONE, no write | `F12CancelIT` | integration | idempotency |
| Cancel stored, `order.status_changed` audit with old/new status and policy version | `F12CancelIT` | integration | invariant 6 |
| Two cancels of one order at once (two event ids) → one status change, one `order.status_changed` | `F12ConcurrentCancelIT` | integration (ExecutorService + CountDownLatch) | U5-I1 |
| A conditional update that finds a changed status re-decides | `F12CancelIT` | integration | race handling |
| Fallback (no model keys) "don't cancel my order" → no cancel, MODEL_DOWN handover | `F12FallbackNeverCancelsIT` | integration | Q2, U5-I3 |
| Low confidence cancel → LOW_CONFIDENCE handover, no change | `F12CancelActionTest` / `F14GatesTest` | unit | U5-I3 |
| e05: ADDRESS_CHANGE REFUSED, address unchanged, audit row | `F13AddressChangeIT` | integration | F13 output |
| PLACED address change → stored, old value audited | `F13AddressChangeIT` | integration | F13 rules |
| Missing address → NEEDS_INFO | `F13AddressChangeActionTest` | unit | F13 failure |
| Model address not in the text → NEEDS_INFO, nothing stored | `F13AddressChangeIT` (WireMock) | integration | Q5, U5-I7 |
| e04 after e05 → SUPERSEDED, no CANCEL, order not cancelled | `F06SupersededIT` | integration | F06 failure (U3 Q3 finished) |
| A stale cancel with no later action on the order → LATE_MESSAGE handover | `F06SupersededIT` | integration | F06 rule |
| e11 → one handover, apologetic reply; resend → DUPLICATE; a new ask → 2 notes | `F14HandoverIT` | integration | F14 failure |
| Two handover requests at once → one OPEN row | `F14ConcurrentHandoverIT` | integration | U5-I4 |
| Cancel while a handover is open → no change, note; lookup still answered | `F14HandoverIT` | integration | F14 read-only rule |
| `GET /admin/handovers?tenant=aurora` lists only aurora; 401 without token; 400 unknown tenant | `F14HandoverAdminIT` | integration | invariant 1 |
| Close → 200; close again → 409; the bot acts again afterwards; `handover.closed` HUMAN audit | `F14HandoverAdminIT` | integration | Q6 |
| Every new kind renders in EN / BANGLISH / BN and passes the guard | `F10ReplyTemplatesTest` (extended) | unit | U5-I6 |
| Action kinds are never sent to the model | `F10ReplyComposerIT` (extended) | integration | Q1 |
| All 12 lines through the webhook: expected statuses, actions and DB state | `F05WebhookActionsIT` (own container) | integration | the data-pack table above |
| Every new query has a tenant filter | `F07ScopeArchTest` (extended) or a repository test | unit | invariant 1 |

---

## Still open (carried forward)

- No delivery date in the export (U6: return windows for refunds).
- U8: a separate DB role for the append-only tables.
- U1 formatting (`spotless:check`).
- U7 (F19): `GUARD_FAILED` and model/database-down handovers; the 15 s webhook budget.
- The README (U8) must say the Gemini free tier is only for invented data.
- The real Haiku run (U4 Q6) needs the user's `ANTHROPIC_API_KEY`.
