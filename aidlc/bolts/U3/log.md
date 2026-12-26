---
unit: U3
name: Safe intake
features: F05, F06, F07
status: done
finished: 2026-12-25
---

# U3 Safe intake: log

## Feature status (final test run, 2026-12-25)

| Feature | Test classes | Tests passing | Runtime verified |
|---|---|---|---|
| F05 Webhook intake and dedup | `F05InboundEventParserTest`, `F05WebhookSecretFilterTest`, `F05WebhookIntakeIT`, `F05ConcurrentDuplicateIT`, `F05LeaseTakeoverIT`, `F05LiveOwnerIT`, `F05SafeFailureIT` | 48/48 | yes |
| F06 Conversation ordering | `F06ArrivalTest`, `F06ConversationOrderIT`, `F06ConversationLockIT` | 9/9 | yes |
| F07 Customer scope | `F07CustomerScopeTest`, `F07OrderIdRedactorTest`, `F07ScopeArchTest`, `F07ScopeIT`, `F07WebhookScopeIT` | 19/19 | yes |

Whole suite (U1 + U2 + U3): **249/249** (`./mvnw -B test`, 1:37). `scripts/verify-data.sh`: OK.

## Unit

- **U3 Safe intake:** F05 Webhook intake and dedup, F06 Conversation ordering, F07 Customer scope.
- **Done when:** `POST /webhook` takes an event once, in customer order, and only ever sees that customer's own data.

## Accepted decisions

Answers to the plan's open questions (the user accepted every proposal, 2026-12-25):
1. **Dedup key:** primary key `(tenant, event_id)`.
2. **Equal `seq`:** only `seq > last_seq` is `IN_ORDER`; an equal or lower seq is `STALE`. (The word was `LATE` in the first draft; the user chose `IN_ORDER / STALE`.)
3. **Stale events in U3:** `PROCESSED`, with `arrival: STALE` stored and audited and `mayChangeState() = false`. U5 adds `SUPERSEDED` and the handover.
4. **Policy time:** the policy in force at `min(sent_at, received_at)`. e01 → `aurora@v2`.
5. **Crashed copy:** a 30 s processing lease. A redelivery after it expires takes over, with exactly one winner.

Other decisions:
- **Secret:** `WEBHOOK_SECRET` from the environment only, header `X-Webhook-Secret`.
  - Compared in constant time over SHA-256 digests.
  - Unset or a placeholder → every call gets 401, plus a WARN log.
  - The placeholder list lives in `core/config/SecretValues`, shared with `ADMIN_TOKEN`.
- **Body:** read as text and parsed strictly. Unknown fields, wrong types, `"1"` for 1, `1.0`, or a seq outside 1..2^31−1 → 422, with one error per field.
- **Duplicates:** a duplicate returns the stored response re-serialised in contract order. Only `status` differs (`DUPLICATE`), and the original `traceId` is kept.
- **Safe failures:** a handler failure returns `FAILED_SAFE` with "a person will reply". It is stored and returned on every redelivery.
- **Waiting for a running copy:** the duplicate wait (10 s) polls without holding any lock, then returns `202 {"eventId","status":"PROCESSING"}`.
- **Leases (after code review):**
  - Each lease has an owner token (`lease_token`). Renewing, completing and releasing all require it.
  - The owner holds an event advisory lock `(2, hashtext(tenant:event_id))` plus the row lock while processing, and re-checks that it still owns the event before running the handler.
  - A takeover needs `pg_try_advisory_xact_lock` on that event lock, so a live owner cannot be displaced.
- **Conversation turn:** `pg_try_advisory_xact_lock(hashtext('conv:'||tenant||':'||from))`, polled every 50 ms. No connection is held while waiting, and every miss renews the lease. The handler runs inside the turn and the processing transaction.
- **Storing never waits for another event's processing:**
  - The conversation insert is `insert … select … where not exists … on conflict do nothing`.
  - `last_seq` is read `for no key update`.
- **Database errors:** a transient error (`DatabaseFailures.isTransient`: connection, timeout, deadlock) releases the lease and returns 503 "nothing was decided; please retry". It is never stored as `FAILED_SAFE`.
- **Timing:** leases and receive times use the injected `Clock`; the duplicate wait uses real elapsed time.
- **Scope:** `CustomerScope` is built from `(tenant, phone)` only. Its policy is the version in force at the policy time (or null).
- **Order-id filter:** `OrderIdRedactor` finds `ORD` followed by any dash anywhere, and `ORD` followed by a space or nothing when it does not follow a letter. Ids are normalised to `ORD-<digits>`, and ids outside the scope become `[order]`.

## Domain words to keep

- **Tables:**
  - `conversation` (PK `tenant, from_e164`; `last_seq`, `handover_open`).
  - `inbound_event` (PK `tenant, event_id`; `body_hash`, `state`, `lease_until`, `lease_token`, `arrival`, `outcome`, `response` jsonb, `processed_at`).
- **Enums:**
  - `Arrival {IN_ORDER, STALE}` (`of`, `nextLastSeq`)
  - `ProcessingState {PROCESSING, DONE}`
  - `EventStatus {PROCESSED, DUPLICATE, SUPERSEDED, FAILED_SAFE, PROCESSING}`
  - `ReplyLanguage {BN, BANGLISH, EN}`
  - `ActionType {LOOKUP, CANCEL, ADDRESS_CHANGE, REFUND_REQUEST, HANDOVER, NONE}`
  - `ActionOutcome {DONE, REFUSED, PENDING_APPROVAL, APPROVED, NEEDS_INFO, HANDED_OVER, NOT_FOUND}`
- **Classes (inbox):**
  - Request and parsing: `WebhookController`, `WebhookProperties`, `InboundEvent` (`bodyHash()`), `InboundEventParser`, `InvalidEventException` (`errors()`).
  - Handling: `EventHandler`, `AcknowledgeHandler` (`DECIDED_BY = "rules:intake-ack"`), `IntakeContext` (`mayChangeState()`).
  - Results: `HandlerResult`, `WebhookResponse`, `Reply`, `ActionResult`.
  - Services and storage:
    - `InboxService` (`receive`, `Outcome`)
    - `ConversationService` (`process`, `failSafe`, `SYSTEM_ACTOR = "system:intake"`)
    - `InboxRepository` (`insertIfAbsent`, `find`, `findForUpdate`, `lockEvent`, `tryLockEvent`, `claimExpired`, `renewLease`, `releaseLease`, `complete`)
    - `ConversationRepository` (`ensure`, `tryLock`, `lastSeqForUpdate`, `setLastSeq`)
- **Classes (scope):** `CustomerScope` (`findOrder`, `orderIds`), `ScopeService.load(tenant, phone, at)` (the only customer-facing reader of `OrderRepository`, enforced by ArchUnit), `OrderIdRedactor` (`redact`, `REPLACEMENT = "[order]"`).
- **Core:** `SecretValues` (`isPlaceholder`, `configured`), `WebhookSecretFilter` (`ROLE_WEBHOOK`), `DatabaseFailures.isTransient`, 503 in `ApiExceptionHandler`.
- **Audit actions (subject `EVENT/<event_id>`):**
  - `event.processed`: actor `RULE`, or `MODEL` when `decidedBy` starts with `model:`. Inputs: `eventIds`, `seq`, `arrival`, `previousLastSeq`, `scopeOrderIds`. Also records `policy_version`.
  - `event.duplicate`, `event.conflict`, `event.failed_safe`: actor `SYSTEM system:intake`.
- **Endpoint:** `POST /webhook` returns 200 / 202 / 401 / 409 / 422 / 503.
- **Config keys:** `orderdesk.webhook.secret` (`WEBHOOK_SECRET`), `duplicate-wait` (10s), `processing-lease` (30s), `max-text-length` (4000), `ack-text`, `safe-failure-text`.

## Invariants (from the plan, all tested)

U3-I1 at most one handler run per event, plus one takeover after a crash, and never while the owner lives. U3-I2 a redelivery returns the stored response. U3-I3 one event at a time per conversation, and `last_seq` never decreases. U3-I4 `STALE` → no state change. U3-I5 order data only through `CustomerScope`. U3-I6 the message text cannot change the tenant, phone or scope. U3-I7 an invalid or unauthenticated request stores nothing.

## Tests

- **Paths:**
  - `src/test/java/com/orderdesk/inbox/` (F05, F06, plus `ControllableEventHandler`)
  - `src/test/java/com/orderdesk/scope/` (F07, plus `ScopeTestData`)
  - `support/Webhook.java`, `support/MutableClockConfig.java`
- **Counts:** 76 U3 tests in 15 classes; 249 in the whole suite.
- **Commands:**
  - `JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F05*,F06*,F07*'`
  - then `./mvnw -B test`.

## Files changed

- **Migrations:** `V5__inbox.sql`, `V6__inbox_lease_owner.sql` (`lease_token`, added at code review because V5 was already applied to the dev volume).
- **Main:**
  - `inbox/` (24 files) and `scope/` (3 files).
  - `core/config/SecretValues`, `core/security/WebhookSecretFilter`, `core/errors/DatabaseFailures`.
  - Modified: `OrderDeskProperties` (uses `SecretValues`), `SecurityConfig`, `ApiExceptionHandler`, `application.yml`.
- **Config:** `.env.example` (`WEBHOOK_SECRET=REPLACE_ME`), `docker-compose.yml` (`WEBHOOK_SECRET`).
- **Tests:** 15 test classes, `ControllableEventHandler`, `ScopeTestData`, `support/{Containers, IntegrationTest, Webhook, MutableClockConfig}`.
- **AIDLC:** `aidlc/bolts/U3/{plan,tests,build,log}.md`, `aidlc/state.md`.

## Code-review findings (4, all fixed)

1. **A takeover could rerun the handler while the first copy was still alive.** Fixed with the owner token, the event lock plus row lock, and the ownership re-check. Test: `F05LiveOwnerIT.anOwnerStillProcessingAfterItsLeaseIsNotTakenOver`.
2. **A copy waiting for its conversation's turn could see its lease expire.** Fixed with the try-lock poll that renews the lease. Test: `F05LiveOwnerIT.anOwnerWaitingForItsTurnKeepsItsLease`.
3. **A transient database error was stored as `FAILED_SAFE` and the retry got 202.** Fixed: the lease is released and the call returns 503. Test: `F05SafeFailureIT.aDatabaseErrorIsA503AndTheRetryProcessesTheEventAtOnce`. Verified on compose with `db` stopped and then started.
4. **The redactor missed `ORD-3001_A`, `refORD-3001`, `ORD 3001` and the dash variants.** Fixed with the new pattern and id normalisation. Tests: 3 new cases in `F07OrderIdRedactorTest`.

Each new test was checked to fail with its fix reverted.

## Where an AI tool was wrong

- **My plan's TX1 blocked behind another event's processing.**
  - A plain `insert … on conflict do nothing` waits for a row updated by an open transaction, so redeliveries could never reach their 202.
  - Then `for update` blocked new events' foreign-key checks.
  - Found by `F05ConcurrentDuplicateIT`; fixed with `where not exists` and `for no key update`; a regression test was added.
- **My `/bolt-test` 202 test was racy** (a fixed 500 ms sleep). It now waits for the first copy to start.
- **`jsonb` re-sorts keys.** The values were equal but the raw redelivery body differed, so it is now re-serialised in contract order.
- **My lease design (found by `/code-review`, not by me):**
  - An expired lease was treated as proof of a crash.
  - Waiting for the conversation counted against the lease.
  - A passing database error became a permanent `FAILED_SAFE`.
  - The order-id filter's `\b` let joined ids through.
- **The first runtime check script stalled.** A `while read` loop broke when its output was cut by `head`. I stopped the script (my own command) and reran the check separately.

## Still open

- No delivery date in the export (U5/U6).
- U8: a separate DB role so the app cannot disable the append-only triggers.
- U1 formatting (`spotless:check` on committed U1 files).
- U5: `SUPERSEDED` and handover for stale state-changing requests; uses `conversation.handover_open`.
- U4: the handler runs inside the conversation turn and transaction, so model calls must stay short (6 s timeout). A slow handler delays the rest of the conversation, not the lease.
- The dev volume holds test events `rt-1` and `rv-1` (and a test `aurora@v3` from U2).
- Branch `dev_junayed` has no upstream yet: the user pushes it with `git push -u origin dev_junayed`.
