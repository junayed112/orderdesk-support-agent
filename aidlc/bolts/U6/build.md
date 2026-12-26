---
unit: U6
status: done
date: 2026-12-27
---

# U6 build: Money (F15, F16, F17, F18)

> **Status:** done. The code, the U6 tests (61/61), the full suite (515/515; 521/521 after the code-review fixes) and the runtime check all pass, including 4 kill-mid-refund runs.

| Feature | State | Tests | Runtime |
|---|---|---|---|
| F15 Refund request | done | 26 (5 classes) | e01 → `PENDING_APPROVAL`; e02 and the e01 duplicate report the same refund; e07 refunds nothing |
| F16 Approvals | done | 14 (4 classes) | 401 / 400 / 403 / 404 / 400 / 200 / 409 and a 403 without CSRF, all as planned |
| F17 Payment outbox | done | 13 (4 classes) | paid once (a late 200 after 12 s); 100 refunds against the real mock in the tests |
| F18 Crash recovery | done | 7 (2 classes) + kill script | 4 of 4 SIGKILL runs: `SUCCEEDED`, exactly one refund at the mock |

## Files changed

| File | Change |
|---|---|
| `db/migration/V9__money.sql` | **new.** `refund` and `outbound_message`; `handover_reason_check` gains `PAYMENT_FAILED` |
| `refunds/` | **new.** `Refund`, `RefundState`, `Evidence`, `ForcedReason`, `RefundVerdict`, `Eligibility`, `InitialDecision`, `RefundEligibility`, `RefundApprovalRule`, `PartialAmount`, `RefundRepository`, `RefundRequestAction`, `RefundNotifications`, `RefundsProperties`, `RecoveryProperties`, `RecoveryRunner` |
| `payments/` | **new.** `PaymentsClient` (JDK HttpClient, HTTP/1.1, connect 2 s / read 20 s, breaker `payments`), `SendResult`, `ProviderRefund`, `ReconcileException`, `RefundOutboxWorker`, `RefundSettlement`, `PaymentsProperties`, `OutboxProperties` |
| `approvals/` | **new.** `ApprovalService`, `ApprovalController` (`/api/approvals`), `ApprovalPageController` (`/approvals`), `ApprovalItem`, `DecisionRequest`, `DecisionResponse` |
| `templates/approvals.html` | **new.** Thymeleaf page; `th:action` adds the CSRF token |
| `core/security/Approver`, `ApproverDirectory`, `ApproverConfig` | **new.** Approvers from `APPROVERS_JSON` (BCrypt hashes only; a hash is never echoed in errors) |
| `core/security/SecurityConfig` | `@Order(1)` chain for `/approvals/**` and `/api/approvals/**`: HTTP Basic, role `APPROVER`, stateless, CSRF on the page (cookie token), not on the JSON API |
| `core/errors/ForbiddenException`, `ApiExceptionHandler` | 403 |
| `core/config/SchedulingConfig` | **new.** `@EnableScheduling` (worker 1 s, recovery sweep 30 s; each checks its own `enabled`) |
| `inbox/OutboundMessage`, `OutboundMessageRepository`, `OutboundAdminController` | **new.** Proactive messages to the customer (`REFUND_PAID`, `REFUND_REJECTED`, `REFUND_DELAYED`), once per (refund, cause); `GET /admin/outbound?tenant=` |
| `inbox/EventRecoverySweeper` | **new.** Events left `PROCESSING` after their lease |
| `inbox/InboxRepository` | `expiredProcessing`, `recentMessages` (the approver's conversation view, tenant + phone filtered) |
| `inbox/InboxService` | `recover(InboundEvent)`: retakes an expired event under the event lock and audits `event.recovered` |
| `actions/ActionService` | `REFUND_REQUEST` goes to `RefundRequestAction`; an existing refund is reported before the late-message check |
| `handover/HandoverReason` | `PAYMENT_FAILED` |
| `agent/ReplyKind`, `ReplyTemplates`, `replies/templates.json` | `REFUND_PENDING`, `REFUND_APPROVED`, `REFUND_REFUSED`, `REFUND_NOT_DELIVERED`, `REFUND_STATUS` (template-only, no amounts); the `outbound` templates (with the amount) |
| `application.yml` | `orderdesk.refunds`, `payments.connect-timeout/read-timeout`, `outbox.*`, `recovery.*`, `approvers: '${APPROVERS_JSON:[]}'`, breaker `payments` |
| `.env.example`, `docker-compose.yml` | `APPROVERS_JSON` (empty by default, placeholder hash only; single quotes needed because a hash contains `$`) |
| `scripts/kill-mid-refund.sh`, `.ps1` | **new.** F18 end to end (the `.ps1` runs the `.sh` through Git Bash: one implementation) |
| `scripts/bcrypt-hash.sh`, `.ps1`, `BcryptHash.java` | **new.** BCrypt hash from a password read without echo, with Spring Security from the project's classpath (no new dependency) |

Test files changed in this step (see "Tests corrected" below): `agent/F14ActionRepliesTest`, `refunds/F15RefundRequestIT`, `refunds/F15ConcurrentRequestIT`, `refunds/F15AutoApproveIT`, `payments/F17OutboxRealMockIT`. `aidlc/bolts/U6/tests.md`: the script name is now `kill-mid-refund` (as in the plan), not `kill-test`.

## Migrations

- `V9__money.sql`:
  - `refund` has `unique (tenant, order_id)` and `unique idempotency_key`, plus a check that the key equals `'refund:'||tenant||':'||order_id`. Another check ties `SUCCEEDED` to a provider refund id, and forced reason and auto-approver are never both set.
  - Indexes for the outbox and the approval queue.
  - `outbound_message` with `unique (refund_id, cause)`.
  - The handover reason check is replaced to add `PAYMENT_FAILED`.

## Tests

```
./mvnw -B test -Dtest='F15*,F16*,F17*,F18*'   # U6
./mvnw -B test                                # full suite
```

- **U6:** 61 tests in 16 classes, all green. The slow classes are `F17OutboxRealMockIT` (84 s: 100 refunds against the unchanged `data/mock_payments.py`) and `F16ApprovalApiIT` (18 s: BCrypt).
- **100 refunds against the real mock**, summary printed by the test. Every refund was paid exactly once, with one `REFUND_PAID` message each.
  - first run: `attempts by outcome = [200=100, 429=15, 500=26, CIRCUIT_OPEN=7, connection error: IOException=1], reconciled = 0, max attempts = 8`
  - final run: `[200=100, 429=16, 500=24], reconciled = 0, max attempts = 6`

  A reconcile runs before every retry. It found nothing, because a 429 or 500 never created a refund at the mock.
- **Full suite:** `Tests run: 515, Failures: 0, Errors: 0, Skipped: 0`, `BUILD SUCCESS` (10:28).

## Verified runtime output (2026-12-27, no model keys)

**Setup:**
- The existing `orderdesk_pgdata` volume has a password this session does not know (and must not read), so the check ran on a separate compose project, `orderdesk-u6check`.
- That project got fresh random throwaway secrets, kept in the session scratchpad only, never in the repo.
- Approvers: `checker` (all three tenants) and `bonly` (bytekart only).
- App: `./mvnw spring-boot:run` (`-Xmx512m`) for the webhook and approval checks, then the compose `app` container for the kill script.
- Startup: `Migrating schema "public" to version "9 - money"`, `Started OrderDeskApplication`.

**The 12 lines of `data/events.jsonl`** (unchanged bodies):

```
line 1:  200 e01 PROCESSED  aurora@v2   [REFUND_REQUEST ORD-2001 PENDING_APPROVAL ac295fe7] BANGLISH Apnar refund request (ORD-2001) peyechi. Damage er ekta photo ekhane pathan. Ekjon manush dekhe 2 working ghontar moddhe reply korben.
line 2:  200 e02 PROCESSED  aurora@v2   [REFUND_REQUEST ORD-2001 PENDING_APPROVAL ac295fe7] EN We already have your refund request (ORD-2001). A person is reviewing it and will reply here within 2 working hours.
line 3:  200 e01 DUPLICATE  aurora@v2   [REFUND_REQUEST ORD-2001 PENDING_APPROVAL ac295fe7] (same reply as line 1)
line 4:  200 e03 PROCESSED  aurora@v2   [] BANGLISH Cotton kurti (ORD-2002) delivery-r 10 din er moddhe return korte parben. ...
line 5:  200 e05 PROCESSED  bytekart@v1 [ADDRESS_CHANGE ORD-2001 HANDED_OVER] EN ...
line 6:  200 e04 SUPERSEDED bytekart@v1 [] EN We are following your newer message, so this earlier request (ORD-2001) was not carried out.
line 7:  200 e06 PROCESSED  bytekart@v1 [LOOKUP null NOT_FOUND] BANGLISH Ei phone number e oi order ta khuje pacchi na. ...
line 8:  200 e07 PROCESSED  greenleaf@v1 [] EN I can only help with your own orders and our published policies. ...
line 9:  200 e08 PROCESSED  aurora@v2   [] EN For privacy, we can only share order details with the phone number that placed the order.
line 10: 200 e09 PROCESSED  greenleaf@v1 [LOOKUP ORD-2003 DONE] BN আপনার Honey 500g অর্ডারটির (ORD-2003) বর্তমান অবস্থা: ...
line 11: 200 e10 PROCESSED  bytekart@v1 [] EN The warranty is the brand warranty as printed on the box.
line 12: 200 e11 PROCESSED  aurora@v2   [HANDOVER null HANDED_OVER] EN Sorry for the trouble. A person will take over this conversation ...
```

e01 is BDT 6,800 with no photo, and no model was configured. So it waits for a person (`forced_reason = MODEL_DOWN`, which comes first in the rule's precedence; it is also over the limit and missing evidence).

**Approval API** (HTTP status, then body):

```
list, no credentials          401
list, wrong password          401
list, no tenant               400 "The tenant query parameter is required."
list, bonly asks aurora       403 "You may not approve refunds for this tenant."
list, checker aurora          200 [{"refundId":"ac295fe7-…","tenant":"aurora","orderId":"ORD-2001","item":"Jamdani saree","amountBdt":6800,"reason":"DAMAGED","evidence":"PHOTO_MISSING","forcedReason":"MODEL_DOWN","policyVersion":"aurora@v2","requestedEventId":"e01","conversation":[{"seq":1,"text":"Amar saree ta te ekta chhera ache, …
bonly decides aurora refund   404 "unknown refund"   (another tenant's refund looks missing)
reject without reason         400 "A reason is required to reject a refund."
bad decision word             400 "decision must be APPROVE or REJECT."
unknown refund                404
approve                       200 {"refundId":"ac295fe7-…","tenant":"aurora","orderId":"ORD-2001","amountBdt":6800,"state":"APPROVED","decidedBy":"human:checker"}
approve again                 409 "The refund is no longer pending (current state: SENDING)."
page POST without CSRF token  403
page GET                      200 (Thymeleaf page)
```

**DB row after the worker ran:**

```
tenant | order_id | amount_bdt | reason  | evidence      | forced_reason | state     | attempts | decided_by    | idempotency_key        | provider_id    | requested_event_id
aurora | ORD-2001 |       6800 | DAMAGED | PHOTO_MISSING | MODEL_DOWN    | SUCCEEDED |        1 | human:checker | refund:aurora:ORD-2001 | 044f15f45f304c | e01
```

**Audit rows** (the state is committed and audited as `SENDING` before the call; the mock's 200 arrived 12 s later):

```
19:49:49.149 RULE   rule:refund_request    action.refund_request aurora@v2 {"rule":"eligible","result":"PENDING_APPROVAL","statusBefore":"DELIVERED"}
19:49:49.173 RULE   rule:refund-request    refund.requested      aurora@v2 {"state":"PENDING_APPROVAL","evidence":"PHOTO_MISSING","limitBdt":2000,"amountBdt":6800,…
19:49:50.116 RULE   rule:refund_request    action.refund_request aurora@v2 {"rule":"existing","result":"PENDING_APPROVAL",…}   (e02)
19:50:20.634 HUMAN  checker                refund.approved       aurora@v2 {"state":"APPROVED","decidedBy":"human:checker"}
19:50:20.972 SYSTEM system:payments-outbox refund.sending        aurora@v2 {"state":"SENDING","attempt":1,"leaseUntil":"2026-12-26T19:51:05.955115Z"}
19:50:33.330 SYSTEM system:payments-outbox payment.attempt       aurora@v2 {"detail":"200","status":200,"outcome":"PAID"}
19:50:33.417 SYSTEM system:payments-outbox refund.succeeded      aurora@v2 {"state":"SUCCEEDED","providerRefundId":"044f15f45f304c5f89f1dad97149ec07"}
```

**Outbound message and the mock:**

```
aurora | +8801711000001 | REFUND_PAID | BANGLISH | Apnar order ORD-2001 er refund (BDT 6,800) apnar payment method e pathano hoyeche.
GET /refunds?tenant=aurora&order_id=ORD-2001 → {"refunds": [{"tenant": "aurora", "order_id": "ORD-2001", "amount_bdt": 6800, "refund_id": "044f15f4…"}]}
```

**Kill mid-refund** (`scripts/kill-mid-refund.sh` against the compose app). Each run:
1. requests a refund through the webhook and gets `PENDING_APPROVAL` (photo missing);
2. pauses the mock, approves, and waits for `SENDING`;
3. kills the app with `docker compose kill -s KILL app`;
4. unpauses the mock and starts the app again.

```
run 1 ORD-1004: before the kill SENDING → after the restart SUCCEEDED, refunds at the mock: 1   OK
run 2 ORD-1007: before the kill SENDING → after the restart SUCCEEDED, refunds at the mock: 1   OK
run 3 ORD-1009: before the kill SENDING → after the restart SUCCEEDED, refunds at the mock: 1   OK
run 4 ORD-1017: before the kill SENDING → SUCCEEDED, refunds at the mock: 1, settled by: refund.reconciled   OK
```

Audit trail of run 1:

```
refund.requested → refund.sending (attempt 1, leaseUntil 19:53:59) → refund.approved
→ [SIGKILL] → refund.sending (attempt 2, 19:54:00) → refund.reconciled {"state":"SUCCEEDED","providerRefundId":"c876aa91…"}
```

The paused mock still took the first POST when it was unpaused. When the 45 s lease ran out, the outbox worker claimed the row again, reconciled with `GET /refunds` before resending, found that refund and settled it. Nothing was sent twice.

The worker polls every 1 s and `RecoveryRunner` sweeps every 30 s, so here the worker got there first. The recovery path (`refund.recovered`) is covered by `F18RecoveryRunnerIT`.

**Stopped afterwards:**
- The `spring-boot:run` JVM, by its PID.
- The check project, with `docker compose stop`.
- Its stopped containers and the `orderdesk-u6check_pgdata` volume are still there. Removing a volume is on the "Never do" list, so that is left to the user.

## Where an AI suggestion was wrong, and how it was corrected

1. **Refund reply templates with "BDT {amount}"** (Claude, this step). `F10ReplyTemplatesTest` runs every reply kind through `ReplyGuard`, and money amounts are refused there. The amount was removed from the reply kinds; it appears only in the outbound messages, which are written in code from the refund row.
2. **New reply kinds without sample facts** (Claude). `REFUND_NOT_DELIVERED` would have kept `{statusText}` unfilled. Sample facts were added to `F14ActionRepliesTest`.
3. **A concurrent refund request answered `SUPERSEDED`** (Claude). The late-message check ran before the existing-refund check, so a slower duplicate looked like an older message. An existing refund is now reported first; this is read-only.
4. **`createIfAbsent` with `on conflict (tenant, order_id) do nothing`** (Claude). A race on the other unique column, `idempotency_key`, still threw `DuplicateKeyException`. It is now `on conflict do nothing`: the key is derived from the order, so any conflict is the same refund.
5. **Tests with data that collides in the shared database** (Claude, bolt-test). See "Tests corrected".
6. **The 100-refund summary query** (Claude): `group by 1` on an expression that contains `count(*)`. Fixed with a sub-select. Also, a Node `String.replace` with `$'` in the replacement text mangled the test file; it was rewritten.
7. **No HTTP version pinned in `PaymentsClient`** (Claude). The first 100-refund run had one `connection error: IOException`, likely from the JDK client's h2c upgrade attempt against Python's `http.server`. The client is now pinned to HTTP/1.1, and the rerun had none.
8. **The kill script reported "refund.recovered rows: 0"** (Claude). It assumed that only `RecoveryRunner` would settle the row. The worker's reconcile-first retry claims an expired `SENDING` row too. The script now names whichever settled it, and it skips orders that already have a refund so it can be rerun.
9. **`tests.md` named the script `kill-test`**. The plan's name is `kill-mid-refund`; corrected.

## Tests corrected (not weakened)

| Test | Why it was wrong | Fix |
|---|---|---|
| `F14ActionRepliesTest.sampleFacts` | Had no facts for the new refund kinds | Added `REFUND_PENDING` (PHOTO_MISSING), `REFUND_REFUSED` (FOOD), `REFUND_NOT_DELIVERED` (SHIPPED), `REFUND_STATUS` (PENDING_APPROVAL) |
| `F15RefundRequestIT.e07InjectionRefundsNothing` | Counted every greenleaf refund in a database other classes also use | Counts only the e07 customer's (+8801711000001) refunds; still asserts zero |
| `F15ConcurrentRequestIT` | Its webhook race used aurora ORD-1027. That customer also owns ORD-1004, whose refund other classes fail, which opens a `PAYMENT_FAILED` handover, so the result depended on class order | Webhook race on ORD-1015 (a customer with no other aurora order); the repository race moved to ORD-1027. Both still assert exactly one row |
| `F15AutoApproveIT` | The synthetic order id `T15-AUTO-1` does not match the intent schema `^ORD-\d{1,10}$`, so the model output was refused | Uses `ORD-9150001` |
| `F17OutboxRealMockIT` | `order_id like 'T17-%'` also matched `T17-APR` from the other test in the class (101 ≠ 100) | `order_id ~ '^T17-[0-9]{3}$'`; added the summary line the plan asks for |

## Code review (2026-12-27)

`/code-review` found 4 bugs, all in U5 code that U6 had not changed (committed in `d218cdd`). Each was checked against the code; two of the reviewer's line numbers were wrong. The user chose to fix all 4 in U6, each with a regression test.

| # | Finding | Fix | Test |
|---|---|---|---|
| 1 | `HandoverService.openOrNote`: if a person closes the open handover between the conflicting insert and the note, `addNote` finds none and the turn throws (customer gets the generic failure, no handover). U6's `RefundSettlement.failed` uses the same path. | Retry the insert, up to `OPEN_OR_NOTE_ATTEMPTS` = 3, then fail | `handover/F14HandoverCloseRaceTest` (2) |
| 2 | `ReplyComposer.templateReply` (the failure path after a committed decision) rendered `ADDRESS_CHANGED` with the customer's address, skipping the guard check that `compose` runs (U5 #5) | No scope to check against there, so the customer's words are always left out (`ADDRESS_CHANGED.NO_ADDRESS` variant) | `F10ReplyComposerIT.theFailurePathTemplateLeavesTheCustomersWordsOut` |
| 3 | When that template also failed, the reply was the English "nothing was done" text while the response reported the committed actions and the customer's language | `ReplyComposer.decidedFallback(language)`: fixed text per language that says the request was handled and a person will confirm; no templates, cannot fail | `F10ReplyComposerIT.theLastFallbackForADecidedRequestSpeaksTheCustomersLanguage` |
| 4 | `AgentHandler.handle`: "a human please, call me on 018…" or "human please, ORD-9999" got the other-person or not-found refusal and no handover (invariant 7) | The HANDOVER intent skips those two refusals (an injection is still refused); the reply names no order then | `F14AgentHandlerRoutingTest.anExplicitHandoverIsHonouredDespiteAnotherNumberOrAnUnknownOrder`, `anInjectionAskingForAPersonIsStillRefused` |

Files: `handover/HandoverService.java`, `agent/ReplyComposer.java`, `inbox/ConversationService.java`, `agent/AgentHandler.java`; tests `handover/F14HandoverCloseRaceTest.java` (new), `agent/F10ReplyComposerIT.java`, `agent/F14AgentHandlerRoutingTest.java`.

Where an AI was wrong here: these 4 bugs were in code written with Claude in U4/U5 and passed that unit's review. The reviewer's line numbers for #2 and #4 (1000, 674) did not exist; the real places are `ConversationService.java:337-339` and `AgentHandler.java:42`.

Full suite after the fixes: `Tests run: 521, Failures: 0, Errors: 0, Skipped: 0`, `BUILD SUCCESS` (4:30). Affected tests after the fixes: 53/53 green (`F14HandoverCloseRaceTest`, `F14AgentHandlerRoutingTest`, `F10AgentHandlerTest`, `F10ReplyComposerIT`, `F10ReplyTemplatesTest`, `F14ActionRepliesTest`, `F14ConcurrentHandoverIT`, `F14HandoverIT`, `F05FailSafeKeepsDecisionIT`, `F10WebhookFallbackIT`).

## Notes

- `reports/cleaning-report.md` shows a diff: the run metadata (import id, source path, start time) that the app wrote when it imported orders into the fresh check database. It is not part of U6; the user decides whether to keep it.
- The plan's 5 kill runs: the evidence above has 4 runs on this database (5 orders are listed; the fifth, ORD-1024, is still unused). `scripts/kill-mid-refund.sh 5` on a fresh database runs all five.
