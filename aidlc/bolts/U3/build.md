---
unit: U3
features: F05, F06, F07
status: done
---

# U3 Safe intake: build

## Feature status

| Feature | Status | Tests | Runtime check |
|---|---|---|---|
| F05 Webhook intake and dedup | done | 6 classes in `inbox/F05*`, 45 cases, all pass | 12 events in file order; e01 redelivery `DUPLICATE`; 401, 422, 409 verified on compose |
| F06 Conversation ordering | done | 3 classes in `inbox/F06*`, 9 cases, all pass | e04 `STALE` after e05, e09 `STALE` after e07; `last_seq` per conversation; `bytekart/ORD-2001` still `SHIPPED` |
| F07 Customer scope | done | 5 classes in `scope/F07*`, 16 cases, all pass | audit rows show each event's scope: e06 and e08 empty, e07/e09 only `ORD-2003` |

## Files changed

| File | Change |
|---|---|
| `src/main/resources/db/migration/V5__inbox.sql` | new: `conversation`, `inbound_event` (PK `tenant, event_id`) |
| `core/config/SecretValues.java` | new: shared placeholder check; `OrderDeskProperties.Admin` now uses it (same behaviour) |
| `core/security/WebhookSecretFilter.java` | new: `X-Webhook-Secret`, constant-time, fail closed |
| `core/security/SecurityConfig.java` | adds the filter; `POST /webhook` needs `ROLE_WEBHOOK` |
| `core/errors/ApiExceptionHandler.java` | `503` problem+json when the database cannot be reached |
| `inbox/` | `WebhookProperties`, `InboundEvent`, `InboundEventParser`, `InvalidEventException`, `Arrival`, `ProcessingState`, `EventStatus`, `ReplyLanguage`, `ActionType`, `ActionOutcome`, `Reply`, `ActionResult`, `HandlerResult`, `WebhookResponse`, `IntakeContext`, `EventHandler`, `AcknowledgeHandler`, `ConversationRepository`, `InboxRepository`, `ConversationService`, `InboxService`, `WebhookController` |
| `scope/` | `CustomerScope`, `ScopeService`, `OrderIdRedactor` |
| `application.yml` | `orderdesk.webhook.*` |
| `.env.example`, `docker-compose.yml` | `WEBHOOK_SECRET` |
| `src/test/.../support/{Containers,IntegrationTest,Webhook}.java` | webhook secret and helpers (from `/bolt-test`) |
| `src/test/.../inbox/F05ConcurrentDuplicateIT.java` | test fix: wait for the first copy to start instead of a fixed 500 ms sleep (see below) |
| `src/test/.../inbox/F06ConversationLockIT.java` | new regression test `aNewMessageIsStoredAtOnceWhileItsConversationIsBusy` |

The `ConversationLock` class named in the plan became `ConversationRepository.lock(...)`. It is one SQL call, so a separate class added nothing.

## Migrations added

`V5__inbox.sql`. Applied to the dev volume (schema 4 → 5).

## Tests

```sh
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test -Dtest='F05*,F06*,F07*'
# Tests run: 70, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS
JAVA_HOME="/c/Program Files/Java/jdk-21" ./mvnw -B test
# Tests run: 243, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS (3:27)
```

`F05ConcurrentDuplicateIT` was run twice more on its own after the fix: both green.

## Verified runtime output (`docker compose up -d --build`, 2026-12-25)

Startup: `Migrating schema "public" to version "5 - inbox"`, then `Started OrderDeskApplication`.

All 12 lines of `data/events.jsonl`, in file order, through the real webhook:

```
line  1: e01 PROCESSED aurora@v2 rules:intake-ack [] [200]
line  2: e02 PROCESSED aurora@v2 rules:intake-ack [] [200]
line  3: e01 DUPLICATE aurora@v2 rules:intake-ack [] [200]
line  4: e03 PROCESSED aurora@v2 rules:intake-ack [] [200]
line  5: e05 PROCESSED bytekart@v1 rules:intake-ack [] [200]
line  6: e04 PROCESSED bytekart@v1 rules:intake-ack [] [200]
line  7: e06 PROCESSED bytekart@v1 rules:intake-ack [] [200]
line  8: e07 PROCESSED greenleaf@v1 rules:intake-ack [] [200]
line  9: e08 PROCESSED aurora@v2 rules:intake-ack [] [200]
line 10: e09 PROCESSED greenleaf@v1 rules:intake-ack [] [200]
line 11: e10 PROCESSED bytekart@v1 rules:intake-ack [] [200]
line 12: e11 PROCESSED aurora@v2 rules:intake-ack [] [200]
```

Failure cases:

| Call | Result |
|---|---|
| e01 again | `200` same body, `status: DUPLICATE`, original `traceId` |
| wrong `X-Webhook-Secret` | `401` `{"title":"Unauthorized","detail":"A valid webhook secret is required."}` |
| tenant `evil`, from `12345` | `422` `"errors":["tenant: unknown tenant","from: not a Bangladesh mobile number"]` |
| e01's id with a different text | `409` "Event e01 was already received with a different body." |

`inbound_event`: e04 `STALE` (seq 1 after 2), e09 `STALE` (seq 1 after e07's 1), all others `IN_ORDER`; all `DONE`/`PROCESSED`. `conversation.last_seq`: aurora/…001 = 3, bytekart/…003 = 3, greenleaf/…001 = 1, others 1. `orders`: `bytekart/ORD-2001` still `SHIPPED`.

`audit_entry` (subject `EVENT`), in processing order:
- e05 `IN_ORDER` prev 0, then e04 `STALE` prev 2.
- e07 `IN_ORDER` prev 0, then e09 `STALE` prev 1.
- e11 `IN_ORDER` prev 2.
- Scope per event: e01/e02/e11 `["ORD-2001"]` (aurora), e03 `["ORD-2002"]`, e04/e05/e10 `["ORD-2001"]` (bytekart's), **e06 `[]`**, e07/e09 `["ORD-2003"]`, **e08 `[]`**.
- `event.duplicate` and `event.conflict` rows for e01.

After the field-order fix: a first reply and its redelivery are byte-identical except `"status"`. `scripts/verify-data.sh`: OK. Stack stopped with `docker compose stop`.

## Where an AI suggestion was wrong, and the correction

1. **Lock waits in PostgreSQL (my design).** The plan's TX1 used a plain `insert into conversation … on conflict do nothing`. PostgreSQL makes such an insert **wait** when the existing row has been updated by an open transaction, even with `do nothing`. While event A of a conversation was processing (and had updated `last_seq`), every redelivery of A and every new message in the conversation blocked in TX1 until A committed. The redelivery never reached its 10 s wait and could not return `202`. `F05ConcurrentDuplicateIT` exposed it.
   - **Fix:** `insert … select … where not exists (…) on conflict do nothing`. The MVCC read sees the committed row and skips the insert.
2. **Row lock too strong (my code).** `select last_seq … for update` blocked the foreign-key check (a key-share lock) of any new event of that conversation.
   - **Fix:** `for no key update`, which is enough because the advisory lock already serialises processing.
   - **Proof:** a regression test fails with the old lock (`expected 1 but was 0`, checked by reverting it) and passes with the fix.
3. **A racy test (written by me in `/bolt-test`).** The 202 test slept a fixed 500 ms before sending the second copy. On a fresh context the first request took longer, so the second copy became the owner. The fix is not a weaker assertion: the test now waits until the handler has really started.
4. **`jsonb` re-sorts keys.** Stored responses came back with a different field order. The content was equal, so the tests (which compare values) passed, but the raw bodies differed. The redelivery now reads the stored JSON back into `WebhookResponse` and writes it again in contract order.

## Deviations from the plan (small, recorded)

- No `ConversationLock` class (see above).
- `event.processed` inputs also record `scopeOrderIds`, so the audit shows exactly which orders a decision could see (useful for F07 and for U4's prompts).
- Lease and receive times use the injected `Clock`; the duplicate wait uses elapsed real time (a fixed test clock never advances).

## Still open

- No delivery date in the export (U5/U6).
- U8: separate DB role for the append-only tables.
- U1 formatting (`spotless:check` on committed U1 files).
- U5: `SUPERSEDED` and handover for stale state-changing requests (plan Q3); `conversation.handover_open`.
- U4: the handler runs inside the conversation lock and transaction, so model calls must stay short (6 s timeout).

## Code review (2026-12-25): 4 findings, all fixed

| # | Finding | Fix | Test (fails without the fix, checked by reverting it) |
|---|---|---|---|
| 1 | A redelivery could take over a lease whose owner was still processing, then run the handler again | `V6__inbox_lease_owner.sql` adds `inbound_event.lease_token`. Renewing, completing and releasing require the token. The owner holds the event's advisory lock `(2, hashtext(tenant:event_id))` and the row lock while processing, and checks it is still the owner (not taken over, not done) before running the handler. A takeover requires `pg_try_advisory_xact_lock` on the event, so a live owner cannot be displaced. A copy that lost the event falls back to the redelivery path. | `F05LiveOwnerIT.anOwnerStillProcessingAfterItsLeaseIsNotTakenOver` |
| 2 | A copy waiting for its conversation's turn could have its lease expire and look crashed | The wait for the turn is now `pg_try_advisory_xact_lock` polled every 50 ms. No connection is held while waiting, and each miss renews the lease (token-fenced). | `F05LiveOwnerIT.anOwnerWaitingForItsTurnKeepsItsLease` |
| 3 | A database error during processing was stored as `FAILED_SAFE` for good, and the retry got 202 | `DatabaseFailures.isTransient` (connection, timeout, deadlock). On such an error the owner releases its lease (`lease_until = epoch`) and the call answers 503, so a retry processes the event at once. `FAILED_SAFE` is only for other errors. The 503 mapping covers transient and recoverable errors, with the wording "nothing was decided; please retry". | `F05SafeFailureIT.aDatabaseErrorIsA503AndTheRetryProcessesTheEventAtOnce` |
| 4 | `OrderIdRedactor` missed ids touching other characters (`ORD-3001_A`, `refORD-3001`) and other separators (`ORD 3001`, en dash) | New pattern: `ORD` plus any dash is found anywhere. `ORD` plus a space or nothing must not follow a letter (so "record 5" is safe). Ids are normalised to `ORD-<digits>` before the scope check. | `F07OrderIdRedactorTest` (3 new cases) |

`MutableClockConfig` (test support) lets `F05LiveOwnerIT` move the clock past the lease while the owner is alive.

Tests after the fixes: U3 76/76; full suite **249/249** (1:54).

Runtime (compose): V6 applied (`now at version v6`); stored events still return `DUPLICATE`. With `db` stopped, a new event got `503` in 2 s. After `db` started, the first retry got 503 (the pool was reconnecting) and the next got `200 PROCESSED`; the row is `DONE/PROCESSED`. `verify-data` OK; stack stopped.
