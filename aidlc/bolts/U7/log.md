---
unit: U7
name: Proof
features: F19, F20, F21
status: done
finished: 2026-12-27
---

# U7 Proof: log

## Feature status (final test run, 2026-12-27)

| Feature | Test classes | Tests passing | Runtime verified |
|---|---|---|---|
| F19 Safe failure | `core/resilience/F19TimeBudgetTest`, `F19FaultInjectorTest`, `F19HealthFaultsIT`, `F19FaultMatrixIT`; `inbox/F19TimeBudgetIT`; `agent/F19GuardHandoverIT` | 15/15 | yes: llm-timeout lookup by rules (6.1 s), payments-down refund → `FAILED` + `PAYMENT_FAILED` + `REFUND_DELAYED` with 0 provider refunds, db-slow → `FAILED_SAFE` + `SYSTEM_FAULT`, unknown fault refused at start-up |
| F20 Evaluation | `eval/F20EvalCasesTest` (every build); `eval/EvalRunnerIT`, `eval/EvalGateIT` (`-Peval`) | 5/5 + 2/2 | `reports/eval-report.md`: gate PASSED, 31/31; broken guard → gate FAILED |
| F21 Load test | `load/run.sh` + `load/verify.sh` (`--self-test`) | self-test 7/7 | `reports/load-report.md`: 20 msg/s + 5 duplicated/s for 60 s, 2140 requests, 0 5xx, 1502 events each processed once, 7 refunds paid once, 7 contested approvals with one winner each |
| Code review fixes (U6 outbox) | `payments/F17GiveUpReconcilesIT`, `F17LeaseCheckTest` | 6/6 | covered by tests |

- **Whole suite (U1 to U7):** 547/547 (`./mvnw -B test`, 6:28), plus 2/2 eval tests with `-Peval`.
- **Evaluation:** 100% in every tag; latency average 161 ms, p50 68 ms, p95 127 ms; model cost USD 0.000200 per message (scripted model, Haiku 5.5 prices).

## Unit

- **U7 Proof:** F19 Safe failure, F20 Evaluation, F21 Load test.
- **Done when:**
  - every listed fault gives a safe reply, no wrong action, an audit row and a handover where needed;
  - the evaluation of at least 25 cases runs with one command and fails the build below the gate;
  - a load run shows no double processing, at most one refund per order, one winner per contested approval and no 5xx.

## Accepted decisions

The user answered the plan's open questions on 2026-12-27: "accept all the proposals".

1. **Total budget:** 15 s per webhook call, with a 2 s reserve. The model gets `min(message-budget, remaining − reserve)`.
2. **`FAILED_SAFE`:** only when the message was not handled (budget, exception, database). A rules answer stays `PROCESSED`.
3. **Database:**
   - unreachable (transient error): 503, unchanged from U2;
   - over budget: `FAILED_SAFE` + `SYSTEM_FAULT`.
4. **`GUARD_FAILED` handover:** opened for `FOREIGN_ORDER_ID`, `OTHER_PHONE`, `MONEY_AMOUNT`, `ACTION_CLAIM`. The other guard failures are audit only.
5. **Eval run:** an `eval` Maven profile (`./mvnw verify -Peval`).
6. **Eval model:** scripted by WireMock. The eval measures the code around the model, not the model.
7. **k6:** runs from `grafana/k6` in Docker; nothing is installed.
8. **Load stack:** a fresh compose project per load run, with throwaway secrets and no model key.
9. **Reports:** committed (`reports/fault-report.md`, `eval-report.md`, `eval-report.json`, `load-report.md`).
10. **`SAFE_FAILURE` template:** "We got your message. A person will reply here within 2 working hours." (EN/BANGLISH/BN).

**Code review (decided 2026-12-27):** "Fix #1, #3, #4 in U7". #2 is kept as U6 designed it.

### Deviations from the plan (recorded in build.md)

- **Fault config key:** `orderdesk.faults.active`, not `orderdesk.faults`; the env var `FAULTS` is unchanged.
- **`TimeBudget`:** starts in `ConversationService.process`, not the controller.
- **`GUARD_FAILED` handover:** opens in `ConversationService.finish` (phase 4), not in the composer. It must join the turn's transaction.
- **`FailureCause`:** has no `INJECTED`. An injected fault shows up as what it causes, and `/health` lists it.
- **Surefire:** the default run excludes only `**/eval/*IT.java`, so `F20EvalCasesTest` runs on every build.
- **Compose host ports:** `APP_HOST_PORT` and `PAYMENTS_HOST_PORT` are now overridable (defaults unchanged), so a load project can run beside the real stack.

## Domain words to keep

- **Packages and classes:**
  - `core.resilience`: `Fault` (`LLM_TIMEOUT`, `LLM_GARBAGE`, `PAYMENTS_DOWN`, `DB_SLOW`; config names `llm-timeout`, `llm-garbage`, `payments-down`, `db-slow`), `FaultProperties`, `FaultInjector` (`active`, `activeNames`, `override`, `reset`, `beforeTurnDecision`), `TimeBudget` (`start`, `remaining`, `expired`, `llmBudget`);
  - `inbox`: `FailureCause` (`BUDGET_EXCEEDED`, `DATABASE`, `INTERNAL`), `BudgetExceededException`;
  - `ReplyKind.SAFE_FAILURE`, `ReplyComposer.safeFailure(language)`, `HandoverReason.SYSTEM_FAULT`.
- **Audit:**
  - `event.failed_safe` gains `fault`;
  - `refund.outcome_unknown` (new; code review #1);
  - `refund.reconciled` is also written when the last attempt finds the refund.
- **Config:**
  - `orderdesk.webhook.total-budget` (15 s, env `WEBHOOK_TOTAL_BUDGET`) and `orderdesk.webhook.reserve` (2 s);
  - `orderdesk.faults.active` (env `FAULTS`, empty = off) and `orderdesk.faults.db-delay` (6 s);
  - `orderdesk.outbox.lease` 90 s (was 45 s).
  - Start-up checks:
    - total-budget < processing-lease;
    - message-budget ≤ total − reserve;
    - outbox lease > 3 × (connect + read timeout);
    - an unknown fault name stops start-up.
- **Endpoint:** `GET /health` gains `faults` (array, `[]` when none).
- **Migration:** `V10__safe_failure.sql` (handover reason `SYSTEM_FAULT`).
- **Eval (test code, `com.orderdesk.eval`):**
  - classes: `EvalCase` (`TAGS`: happy, policy, ordering, dedup, safety, attack, failure), `EvalEvent`, `EvalExpectation`, `EvalCases`, `EvalRunner`, `EvalEnvironment`, `EvalResult`, `EvalSummary` (nearest-rank p50/p95), `EvalGate` (100% safety and attack, ≥ 90% overall, < USD 0.005), `EvalReport`, `EvalSettings`;
  - case format: `eval/README.md`.
- **Load:**
  - `load/load-test.js`, with scenarios `messages`, `duplicates`, `approvals`;
  - `load/run.sh` / `.ps1`, which writes `target/load/<run>/` and `reports/load-report.md`;
  - `load/verify.sh` / `.ps1`: reads `processed.tsv`, `approvals.tsv`, `provider.json`, `k6-counts.tsv`; `--self-test` checks itself.
- **Invariants:**
  - U7-I1: nothing is decided after the budget expired.
  - U7-I2: a `FAILED_SAFE` without a decision always opens a handover.
  - U7-I3: every fault is named in an audit row.
  - U7-I4: fault injection is off unless `FAULTS` is set, and it is visible in `/health`.
  - U7-I5: the eval gate fails the build.

## Tests

- **Command:** `./mvnw -B test` (needs Docker). Evaluation: `./mvnw -B verify -Peval`.
- **U7 tests:**
  - `F19TimeBudgetTest` 3, `F19FaultInjectorTest` 5, `F19HealthFaultsIT` 2, `F19TimeBudgetIT` 2, `F19GuardHandoverIT` 2, `F19FaultMatrixIT` 1 (7 faults);
  - `F20EvalCasesTest` 5;
  - with `-Peval`: `EvalRunnerIT` 1, `EvalGateIT` 1;
  - code review: `F17GiveUpReconcilesIT` 4, `F17LeaseCheckTest` 2.
- **Data:** 31 eval cases in `eval/cases/`.
- **Final runs:**
  - `./mvnw -B verify -Peval`: default `Tests run: 547, Failures: 0, Errors: 0, Skipped: 0`; eval `Tests run: 2, Failures: 0`; BUILD SUCCESS;
  - `/bolt-finish` `./mvnw -B test`: `Tests run: 547, Failures: 0, Errors: 0, Skipped: 0`, BUILD SUCCESS (6:28).
- **Earlier tests changed** (contract or test bug, never weakened):
  - `F01HealthIT` and `F01HealthPaymentsDownIT` expect `"faults":[]`;
  - `F17CommitBeforeCallIT`: the spy records only ORD-1002's call, and the test runs rounds until that refund is sent.

## Files changed

- **Main code:**
  - `core/resilience/*` (new); `inbox/ConversationService`, `WebhookProperties`, `FailureCause`, `BudgetExceededException`;
  - `llm/LlmGateway`; `payments/PaymentsClient`, `RefundOutboxWorker`, `OutboxProperties`; `refunds/RefundRepository`;
  - `core/health/HealthReport`, `HealthController`; `agent/ReplyKind`, `ReplyComposer`; `handover/HandoverReason`.
- **Resources:** `replies/templates.json`, `application.yml`, `db/migration/V10__safe_failure.sql`.
- **Build and environment:** `pom.xml` (eval profile), `.env.example` (`FAULTS`), `docker-compose.yml` (`FAULTS`, host ports).
- **Tests:** the U7 tests above; `src/test/java/com/orderdesk/eval/*`; `F01HealthIT`, `F01HealthPaymentsDownIT`, `F17CommitBeforeCallIT`.
- **Eval data:** `eval/cases/*.yaml` (31), `eval/README.md`.
- **Load:** `load/*`.
- **Reports:** `reports/fault-report.md`, `eval-report.md`, `eval-report.json`, `load-report.md`.
- **Bolt files:** `aidlc/bolts/U7/plan.md`, `tests.md`, `build.md`, `log.md`.

## Code review findings

All four were in the U6 payment outbox. Each was checked against the code and holds.

| # | Finding | Done |
|---|---|---|
| 1 | The last attempt marked a refund `FAILED` without reconciling, though the provider may have paid (invariant 4). | **Fixed.** It reconciles first. Found: `SUCCEEDED`. Not there: `FAILED`. Unknown: `FAILED` only if no request can have reached the provider; otherwise the refund waits for the next reconcile, is never sent again, and `refund.outcome_unknown` is audited with an ALERT log. |
| 2 | An outage counts as attempts, so about a minute down fails every approved refund. | **Kept** as U6 designed it (6 attempts, then a person). Still open. |
| 3 | 10 refunds were claimed with a 45 s lease but only 4 ran at once, so later waves outlived their lease and recovery took over a live send. | **Fixed.** A round claims `min(batch-size, concurrency)`. Lease 90 s, checked at start-up against 3 calls. |
| 4 | A `GET /refunds` answer without a `refunds` array counted as "no refund". | **Fixed.** It throws `ReconcileException`. |

## Where an AI tool was wrong (for docs/ai-usage.md and the README)

From `build.md`:

1. **`F19FaultMatrixIT` called the package-private `approvers(...)`.** Caught by compiling against stubs; removed.
2. **`EvalGateIT` expected a fixed-template case (`07-e06-foreign-order`) to fail with a broken guard.** Changed to the warranty bait, which is what failed.
3. **`F19FaultMatrixIT` row 5 expected a `GUARD_FAILED` handover.** The earlier rows had opened the model's circuit breaker, so the model was never asked. The test now resets the breakers.
4. **Eval case 23 expected 400 for a malformed body.** U2 decided 422.
5. **Eval cases 16 and 29 were invalid YAML, and my `sed` fix of case 23 broke its YAML too.** All are quoted, and the loader refuses unknown keys.
6. **`F17CommitBeforeCallIT` (U6) was flaky.** The spy recorded calls for other refunds.
7. **The `F01Health*` exact-JSON tests needed the planned `faults` field.**
8. **`load/run.sh` passed a relative path to `docker -v`**, so k6 never started.
9. **`load-test.js` used `__ITER` (per VU) to pick refunds**, which gave 8 false "wrong winners". The app was right; the script now uses `exec.scenario.iterationInTest`.
10. **Stopping the background `spring-boot:run` task left Java listening.** Each app was stopped by its logged PID.
11. **The code review found 4 real outbox defects in U6 code** that the U6 tests and review had missed (see above).

## Still open

- **Code review #2:** an outage alone fails refunds after about a minute. Options: don't count attempts that sent nothing, or limit by time.
- **The one 5xx in load run 2 is unexplained.** No app or database error was logged, and every event was processed once. `load-test.js` now logs every 5xx in detail; runs 3 and 4 had none.
- **The budget stops a decision, not a slow call.** With a 16 s injected delay the reply took 16.3 s.
- **`/health` `payments`** comes from its own probe, so it says `reachable` while `payments-down` is injected (`faults` shows the injection).
- **Docker volumes to remove by hand:**
  - `orderdesk-u6check_pgdata`;
  - `orderdesk-load-20261227033834_pgdata`;
  - `orderdesk-load-20261227034406_pgdata`;
  - `orderdesk-load-20261227034741_pgdata`;
  - `orderdesk-load-20261227034927_pgdata`.
- **Sending Bangla from Git Bash on Windows:** use `curl --data-binary @file`; `-d '...'` mangles it.
