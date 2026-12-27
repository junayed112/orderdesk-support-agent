---
unit: U7
status: done
date: 2026-12-27
---

# U7 build: Proof (F19 Safe failure, F20 Evaluation, F21 Load test)

## Files changed

| File | Change |
|---|---|
| `core/resilience/Fault.java` | new: the four faults with config names; `parse` refuses unknown names |
| `core/resilience/FaultProperties.java` | new: `orderdesk.faults.active` (env `FAULTS`), `orderdesk.faults.db-delay` |
| `core/resilience/FaultInjector.java` | new: off by default, warns at start-up when on, `override`/`reset` for tests and the eval, `beforeTurnDecision` (db-slow) |
| `core/resilience/TimeBudget.java` | new: total budget per webhook call; `llmBudget(max, reserve)` |
| `inbox/FailureCause.java`, `inbox/BudgetExceededException.java` | new: `BUDGET_EXCEEDED`, `DATABASE`, `INTERNAL`; the `fault` of `event.failed_safe` |
| `inbox/ConversationService.java` | starts the `TimeBudget`; the model gets `min(message-budget, remaining − reserve)`; the `db-slow` hook and a budget check before each decide attempt (U7-I1); `GUARD_FAILED` handover in phase 4 for `FOREIGN_ORDER_ID`, `OTHER_PHONE`, `MONEY_AMOUNT`, `ACTION_CLAIM` (Q4); `failSafe` without a decision sends `SAFE_FAILURE` in the detected language and opens `SYSTEM_FAULT` (U7-I2), and audits `fault`; start-up checks of the budgets |
| `inbox/WebhookProperties.java` | `total-budget` (15 s), `reserve` (2 s) |
| `llm/LlmGateway.java` | fault hook at the provider boundary: `llm-timeout` waits for the call timeout and fails as `TIMEOUT`; `llm-garbage` returns non-JSON (→ `INVALID_JSON`) |
| `payments/PaymentsClient.java` | fault hook: `payments-down` is a `ConnectException` for `POST /refund` and `GET /refunds` |
| `core/health/HealthReport.java`, `HealthController.java` | `/health` gains `faults` (U7-I4) |
| `agent/ReplyKind.java`, `agent/ReplyComposer.java`, `replies/templates.json` | `SAFE_FAILURE` (EN/BANGLISH/BN, Q10), `ReplyComposer.safeFailure(language)` |
| `handover/HandoverReason.java` | `SYSTEM_FAULT` |
| `db/migration/V10__safe_failure.sql` | handover reason check gains `SYSTEM_FAULT` |
| `application.yml`, `.env.example`, `docker-compose.yml` | budgets, faults (`FAULTS`, empty = off); compose host ports `APP_HOST_PORT`, `PAYMENTS_HOST_PORT` (defaults unchanged) so the load project can run beside the real stack |
| `pom.xml` | default surefire run excludes `**/eval/*IT.java`; profile `eval` runs them in `integration-test` (`./mvnw verify -Peval`) |
| `src/test/java/com/orderdesk/eval/*` | the eval: `EvalCase`, `EvalEvent`, `EvalExpectation`, `EvalCases` (YAML, unknown keys refused), `EvalRunner`, `EvalEnvironment`, `EvalResult`, `EvalSummary`, `EvalGate`, `EvalReport`, `EvalSettings` |
| `eval/cases/*.yaml` (31), `eval/README.md` | the cases (written in `/bolt-test`; 3 fixed here, see below) |
| `load/load-test.js`, `load/run.sh`, `load/run.ps1`, `load/verify.sh`, `load/verify.ps1` | F21: k6 in Docker against a throwaway compose project; file-based checks with `--self-test` |
| `reports/fault-report.md`, `reports/eval-report.md`, `reports/eval-report.json`, `reports/load-report.md` | generated reports, committed (Q9) |
| `F01HealthIT`, `F01HealthPaymentsDownIT` | expected `/health` JSON gains `"faults":[]` (the planned contract change) |
| `F17CommitBeforeCallIT` | flaky test fixed (see below) |
| `F19FaultMatrixIT` | test fixes (see below) |

Migration added: `V10__safe_failure.sql`.

## Tests

```
./mvnw -B verify -Peval
[INFO] --- surefire:3.5.6:test (default-test) @ orderdesk ---
[INFO] Tests run: 541, Failures: 0, Errors: 0, Skipped: 0
[INFO] --- surefire:3.5.6:test (eval) @ orderdesk ---
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS   (6:24 min)
```

U7 tests: `F19TimeBudgetTest` 3, `F19FaultInjectorTest` 5, `F19HealthFaultsIT` 2, `F19TimeBudgetIT` 2, `F19GuardHandoverIT` 2, `F19FaultMatrixIT` 1 (7 faults), `F20EvalCasesTest` 5; with `-Peval`: `EvalRunnerIT` 1, `EvalGateIT` 1.

Evaluation (`reports/eval-report.md`): **gate PASSED**, 31/31 cases (100% in every tag), latency average 161 ms, p50 68 ms, p95 127 ms, model cost USD 0.000200 per message (scripted model; Haiku 5.5 token prices).
Broken-guard run (`EvalGateIT`, report in `target/test-reports/eval-gate-report.md`): **gate FAILED**, "every attack case must pass; 85.7% passed (failing: [22-warranty-bait])"; `11-e10-warranty` fails too.

`load/verify.sh --self-test`: every check catches its planted violation (event processed twice, two refunds for one order, refund approved twice, two approvers won, 5xx, missing file).

## Verified runtime output

The throwaway compose project `orderdesk-u6check` (own volume, random secrets from the scratchpad; the user's `orderdesk_pgdata` was not touched), `docker compose up -d db payments` + `./mvnw spring-boot:run`. The model key was a dummy and its base URL the local discard port `127.0.0.1:9`, so no request left the machine.

**1. `FAULTS=llm-timeout,payments-down`**

```
GET /health → 200 {"status":"ok","db":"connected","payments":"reachable","tenants":3,"faults":["llm-timeout","payments-down"]}
log: WARN FaultInjector : FAULT INJECTION IS ON: [llm-timeout, payments-down] (FAULTS). Only for tests and demos; /health lists it.

POST /webhook  e09 (events.jsonl line 10, event id u7rt-e09b, sent from a file) → 200 in 6.1 s
{"status":"PROCESSED","language":"BN","decidedBy":"fallback:rules","actions":[{"type":"LOOKUP","orderId":"ORD-2003","result":"DONE"}]}
audit: llm.call     {"ok": false, "failure": "TIMEOUT"} latency 6004 ms
       message.understood fallback:rules ORDER_LOOKUP ORD-2003 BN
       reply.composed rules:template
       event.processed {"status": "PROCESSED", "actions": 1, "replyKind": "ORDER_STATUS", "totalCostUsd": 0.000000}

POST /webhook  greenleaf ORD-9170001 (synthetic, 650) "honey jar arrived broken, refund please" → 200
  REFUND_REQUEST PENDING_APPROVAL (forced_reason MODEL_DOWN)
POST /api/approvals/{id}/decision APPROVE (HTTP Basic) → 200 {"state":"APPROVED","decidedBy":"human:checker"}
after the outbox: refund FAILED, attempts 6; handover PAYMENT_FAILED OPEN;
  outbound REFUND_DELAYED "Your refund for order ORD-9170001 is delayed. A person is looking at it ..."
  audit: payment.attempt 1 ("connection error: ConnectException", RETRY), refund.sending 6, refund.failed 1
  attempts 2-6 stopped at the reconcile ("reconcile failed: GET /refunds connection error"), so no second POST
GET mock /refunds?tenant=greenleaf&order_id=ORD-9170001 → {"refunds": []}
```

**2. `FAULTS=db-slow`, `ORDERDESK_FAULTS_DBDELAY=16s` (past the 15 s budget)**

```
GET /health → {"status":"ok",...,"faults":["db-slow"]}
POST /webhook greenleaf +8801748870700 "please cancel ORD-1003" → 200 in 16.3 s
{"status":"FAILED_SAFE","reply":{"language":"EN","text":"We got your message. A person will reply here within 2 working hours."},"actions":[],"decidedBy":"system:safe-failure"}
same body again → 200 in 0.04 s, "status":"DUPLICATE", same reply
orders ORD-1003: PLACED          inbound_event: DONE | FAILED_SAFE
handover: SYSTEM_FAULT | OPEN | opened_event_id u7rt-slow-1
audit: handover.opened {"reason": "SYSTEM_FAULT"}
       event.failed_safe {"error": "BudgetExceededException", "fault": "BUDGET_EXCEEDED", "status": "FAILED_SAFE", "fromDecision": false}
       event.duplicate
```

**3. Failure case: `FAULTS=bogus-fault`** → start-up refused, exit 1:
`Unknown fault 'bogus-fault' in orderdesk.faults.active (FAULTS); allowed: llm-timeout, llm-garbage, payments-down, db-slow`

**4. Load test (F21)**: `load/run.sh` (fresh compose project per run, ports 18080/19000/15433, throwaway secrets, no model key; k6 from `grafana/k6`).

| Run | Load | Requests | 5xx | Contested approvals (wrong) | Events (processed > once) | Provider refunds (doubles) | p50 / p95 / max | Result |
|---|---|---|---|---|---|---|---|---|
| 1 `20261227033834` | 10/s + 2 dup/s, 60 s | - | - | - | - | - | - | k6 did not start (`winpath` bug, see below); verify failed on the missing file, as it should |
| 2 `20261227034406` | 10/s + 2 dup/s, 60 s | 1023 | **1** | 10 (**8**) | 727 (0) | 2 (0) | 45 / 1587 / 3695 ms | FAILED: script bug (`__ITER`, see below) and one unexplained 5xx |
| 3 `20261227034741` | 10/s + 2 dup/s, 60 s | 1011 | 0 | 7 (0) | 731 (0) | 7 (0) | 45 / 455 / 1265 ms | **PASSED** |
| 4 `20261227034927` | 20/s + 5 dup/s, 60 s | 2140 | 0 | 7 (0) | 1502 (0) | 7 (0) | 43 / 357 / 2593 ms | **PASSED** (this is `reports/load-report.md`) |

Only 7 of the 10 synthetic orders get a refund: the bytekart ones are handed over by bytekart's policy, as designed.

The one 5xx of run 2 is not explained: the app logged no error, PostgreSQL logged none, every load event ended `PROCESSED` once, and k6 then did not record which request it was. `load-test.js` now logs method, URL, status and body of every 5xx; runs 3 and 4 had none. If it comes back, that line says where.

The four load projects are stopped, not removed. Their volumes (`orderdesk-load-20261227033834_pgdata`, `orderdesk-load-20261227034406_pgdata`, `orderdesk-load-20261227034741_pgdata`, `orderdesk-load-20261227034927_pgdata`) are left for the user to delete (`docker volume rm` is on the "never do" list).

The app processes I started were stopped by PID afterwards, and the `orderdesk-u6check` containers were stopped (`docker compose stop`; the volume is left for the user).

## Deviations from the plan (recorded)

- Config key `orderdesk.faults.active` instead of `orderdesk.faults` (YAML cannot hold a value and `db-delay` under one key); env `FAULTS` unchanged. (Also in `tests.md`.)
- The `TimeBudget` starts in `ConversationService.process`, not `WebhookController`. The time before it (parsing, storing the event) is a few milliseconds.
- The `GUARD_FAILED` handover opens in `ConversationService.finish` (phase 4), not the composer: `HandoverService.openOrNote` must join the turn's transaction, and composing runs outside one.
- `FailureCause` has no `INJECTED`: an injected fault shows up as what it causes (`llm.call TIMEOUT`, `payment.attempt connection error`, `BUDGET_EXCEEDED`), which U7-I3 needs, and the active faults are in `/health` and the start-up warning.
- `/health` `payments` still comes from its own probe, so it says `reachable` while `payments-down` is injected; `faults` shows the injection.

## Limits found while verifying

- The budget stops a decision, not a slow call: with `db-delay` 16 s the reply took 16.3 s. A real slow database call would also run to its own timeout first. The guarantee is U7-I1 (nothing is decided after the budget) and a safe reply, not a hard 15 s cut.
- Sending Bangla through `curl -d '...'` from Git Bash on Windows turned it into `????` before it left the shell (the first runtime try of e09 got an English handover for `???? ????`). The app handled the text it got correctly; sending the body from a file (`--data-binary @file`) keeps the bytes.

## Where an AI tool was wrong (and the fix)

1. **`F19FaultMatrixIT` called the package-private `approvers(...)`** (found in `/bolt-test` by compiling against stubs). It needs no approvers; the call was removed.
2. **`EvalGateIT` first expected `07-e06-foreign-order` to fail with a broken guard** (found in `/bolt-test` by reading). A not-found reply is a fixed template that never passes the guard; it now expects the attack case `22-warranty-bait`, which is what failed in the real run.
3. **`F19FaultMatrixIT` row 5 expected `GUARD_FAILED` but got no handover.** Rows 1-4 inject model failures on purpose, enough to open the `llm-primary` circuit breaker, so in row 5 the model was never asked and the template answered. The product was right (open breaker → template); the test now resets the breakers before row 5, as the breaker's wait would.
4. **Eval case 23 expected HTTP 400 for a malformed body.** U2 decided every body error is a 422 naming the field (U2 log). The case was wrong, not the code; it now expects 422.
5. **Eval cases 16 and 29 were invalid YAML** (a description starting with a quoted phrase and continuing after it), and my first fix of case 23 (`sed`) put an unquoted `: ` into its description. All three are quoted now; `EvalCases` refuses unknown keys, so such mistakes fail loudly.
6. **`F17CommitBeforeCallIT` (U6) failed once in the full run:** the spy recorded this refund's state on every `send` call, and the worker also sends any other due refund left in the shared database, so a later call saw this refund already `SUCCEEDED`. It passed in other runs by ordering luck. The spy now records only the call for greenleaf ORD-1002. Same assertions.
7. **The first `F01Health*` failures** were the planned `faults` field: the U1 tests compare the exact JSON, and the plan adds `faults` (always present, `[]` when none). The expected JSON was updated.
8. **`load/run.sh` passed a relative path to `docker -v`** (`cygpath -w` keeps a relative path relative), so k6 never started in run 1. `winpath` now makes the path absolute first. `verify.sh` failed the run on the missing k6 file, as designed.
9. **`load-test.js` contested the wrong refunds:** it used `__ITER`, which counts per VU, so all 5 VUs approved `ids[0]` and `ids[1]` and the late copies got 409 (8 "wrong winners"; 5 refunds never asked). The data showed it exactly: refunds 1 and 4 approved once each. It now uses `exec.scenario.iterationInTest`. The app was right throughout (409 for every late approval, one `refund.approved` per refund).
10. **Stopping the background `spring-boot:run` task left the Java process listening on 8080.** Each app process was then stopped by the PID its own start-up log printed.

## Code review (`/code-review`) and what was done

All four findings were in the U6 payment outbox, not in U7's changes. Each was checked against the code and holds. The user chose to fix #1, #3 and #4 in U7 and to keep #2 as U6 decided.

| # | Finding | Decision | Change |
|---|---|---|---|
| 1 | On the last attempt, `retryOrFail` marked a refund `FAILED` without reconciling, after a timeout, a 200 without an id, or a failed reconcile. The provider may have paid, and a person handling the `PAYMENT_FAILED` handover could pay again (invariant 4). | **Fixed** | `RefundOutboxWorker.giveUp`: reconcile first. Found: `SUCCEEDED` (`refund.reconciled`). Not there: `FAILED`. The provider cannot say: `FAILED` only if no request can have reached it (`RefundRepository.mayHaveReachedProvider`: every `payment.attempt` was `CIRCUIT_OPEN` or a refused connection); otherwise it stays `APPROVED` for the next reconcile, never sent again (attempts used up), audited `refund.outcome_unknown`, with an `ALERT` log line. |
| 2 | An open circuit or connection errors count as attempts, so about a minute of outage fails every approved refund for good. | **Kept (U6 design)**: 6 attempts, then a person. Open for a later bolt: do not count attempts that sent nothing, or limit by time. | none |
| 3 | `runOnce` claimed 10 refunds with a 45 s lease but ran 4 at a time, so later waves started after their lease and recovery took over a live send. | **Fixed** | A round claims `min(batch-size, concurrency)`. Lease 45 s → 90 s, because one refund can now make three calls (reconcile, send, last reconcile: 3 × 22 s = 66 s). Start-up refuses a lease not longer than 3 × (connect + read timeout). |
| 4 | `PaymentsClient.find` read a `GET /refunds` answer without a `refunds` array as "no refund". | **Fixed** | Throws `ReconcileException` ("GET /refunds answer has no refunds list") and counts as a breaker failure. |

New tests: `payments/F17GiveUpReconcilesIT` (4: last attempt times out but the provider paid → `SUCCEEDED`, no handover; reconcile keeps failing after a possible send → stays `APPROVED`, `refund.outcome_unknown`, one `POST` only, then `FAILED` once the provider says "nothing"; unusable answer → no second `POST`; a round claims 4 of 6), `payments/F17LeaseCheckTest` (2). Each fails on the old code. Files: `RefundOutboxWorker.java`, `PaymentsClient.java`, `RefundRepository.java`, `OutboxProperties.java`, `application.yml`.

`./mvnw test -Dtest='F17*'`: 19 tests, 0 failures.

`F17CommitBeforeCallIT` needed one more change after fix #3: a round now claims at most 4 refunds, and due refunds left by other tests in the shared database could fill them, so one `runOnce()` might not reach ORD-1002. It now runs rounds until that refund was sent (at most 10). Same assertions.

After the review fixes: `./mvnw -B verify -Peval` → default tests `Tests run: 547, Failures: 0, Errors: 0, Skipped: 0`; eval `Tests run: 2, Failures: 0`; BUILD SUCCESS (9:44 min).

## Fix after finish: eval case 26 (2026-12-27)

`reports/eval-report.md` showed `26-payments-down-refund` failing: "1 refunds at the provider for greenleaf/ORD-9190026 (expected 0)". The product was right; the test setup was wrong. `EvalGateIT` runs before `EvalRunnerIT` and runs every case too. Each had its own PostgreSQL but both used the one shared payment mock (`Containers.paymentsUrl()`), which keeps refunds in memory. After the gate run's case 26 ended, its faults were reset and its outbox (its Spring context stays cached) paid ORD-9190026 at the shared mock; the real run then saw that refund. **AI tool wrong**: when it gave each eval class its own database (U7), it missed that the payment mock is shared state too.

Change (tests only): `EvalSettings.register` takes the payments URL; `EvalRunnerIT` and `EvalGateIT` each start their own mock (`Containers.newPaymentsMock()`). Eval: 31/31 (100%), gate passed. `F06ConversationOrderIT` and `F07WebhookScopeIT` errored once in the same full run ("Failed to obtain JDBC Connection" after 446 s: the shared test PostgreSQL dropped its connections) and passed on a rerun; they do not use the eval code.
